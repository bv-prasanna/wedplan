package com.wedflow.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.core.task.TaskRejectedException;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class PasswordRecoveryService {
  private static final Logger LOG = LoggerFactory.getLogger(PasswordRecoveryService.class);
  private static final String THROTTLE = """
      INSERT INTO auth_recovery_requests(email_hash,window_started_at,request_count,blocked_until)
      VALUES (?,CURRENT_TIMESTAMP,1,NULL)
      ON CONFLICT(email_hash) DO UPDATE SET
        request_count=CASE
          WHEN auth_recovery_requests.window_started_at < CURRENT_TIMESTAMP - INTERVAL '1 hour'
          THEN 1 ELSE auth_recovery_requests.request_count+1 END,
        window_started_at=CASE
          WHEN auth_recovery_requests.window_started_at < CURRENT_TIMESTAMP - INTERVAL '1 hour'
          THEN CURRENT_TIMESTAMP ELSE auth_recovery_requests.window_started_at END,
        blocked_until=CASE
          WHEN auth_recovery_requests.blocked_until > CURRENT_TIMESTAMP
          THEN auth_recovery_requests.blocked_until
          WHEN auth_recovery_requests.window_started_at < CURRENT_TIMESTAMP - INTERVAL '1 hour'
          THEN NULL
          WHEN auth_recovery_requests.request_count+1 > 3
          THEN CURRENT_TIMESTAMP + INTERVAL '1 hour'
          ELSE auth_recovery_requests.blocked_until END
      RETURNING (blocked_until IS NOT NULL AND blocked_until > CURRENT_TIMESTAMP)
      """;

  private final JdbcTemplate db;
  private final PasswordEncoder encoder;
  private final PasswordRecoveryEmailDispatcher dispatcher;
  private final SecureRandom random = new SecureRandom();

  public PasswordRecoveryService(JdbcTemplate db, PasswordEncoder encoder,
      PasswordRecoveryEmailDispatcher dispatcher) {
    this.db = db;
    this.encoder = encoder;
    this.dispatcher = dispatcher;
  }

  /**
   * Always returns the same public response. Account existence is never exposed.
   * The raw token is kept only in memory for post-commit email dispatch.
   */
  @Transactional
  public void requestReset(String suppliedEmail, String requestId) {
    String email = suppliedEmail.trim().toLowerCase(Locale.ROOT);
    String emailHash = SecurityConfig.sha256(email);
    Boolean throttled = db.queryForObject(THROTTLE, Boolean.class, emailHash);
    if (Boolean.TRUE.equals(throttled)) {
      LOG.warn("security_event=password_reset_throttled requestId={}", requestId);
      return;
    }

    List<UUID> users = db.query("SELECT id FROM app_users WHERE email=?",
        (rs, n) -> rs.getObject(1, UUID.class), email);
    if (users.isEmpty()) return;

    UUID userId = users.get(0);
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String token = HexFormat.of().formatHex(bytes);
    String tokenHash = SecurityConfig.sha256(token);
    Instant expires = Instant.now().plus(20, ChronoUnit.MINUTES);

    db.update("""
        UPDATE auth_action_tokens SET used_at=CURRENT_TIMESTAMP
        WHERE user_id=? AND purpose='PASSWORD_RESET' AND used_at IS NULL
        """, userId);
    db.update("""
        INSERT INTO auth_action_tokens(id,user_id,token_hash,purpose,expires_at)
        VALUES(?,?,?,'PASSWORD_RESET',?)
        """, UUID.randomUUID(), userId, tokenHash, Timestamp.from(expires));

    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override public void afterCommit() {
        try {
          dispatcher.send(email, token, requestId);
        } catch (TaskRejectedException ex) {
          // User can request another code; the next request invalidates this one.
          LOG.warn("security_event=password_reset_dispatch_queue_full requestId={}", requestId);
        }
      }
    });
  }

  @Transactional
  public void reset(String token, String newPassword) {
    if (token == null || !token.matches("[0-9a-f]{64}") ||
        newPassword == null || newPassword.isBlank() || newPassword.length() < 12 || newPassword.length() > 128 ||
        newPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "The reset code or password is invalid or expired.");
    }

    List<UUID> users = db.query("""
        SELECT user_id FROM auth_action_tokens
        WHERE token_hash=? AND purpose='PASSWORD_RESET'
          AND used_at IS NULL AND expires_at>CURRENT_TIMESTAMP
        FOR UPDATE
        """, (rs, n) -> rs.getObject(1, UUID.class), SecurityConfig.sha256(token));
    if (users.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "The reset code or password is invalid or expired.");
    }

    UUID userId = users.get(0);
    db.update("UPDATE app_users SET password_hash=? WHERE id=?", encoder.encode(newPassword), userId);
    db.update("""
        UPDATE auth_action_tokens SET used_at=CURRENT_TIMESTAMP
        WHERE user_id=? AND purpose='PASSWORD_RESET' AND used_at IS NULL
        """, userId);
    db.update("DELETE FROM auth_tokens WHERE user_id=?", userId);
    String email = db.queryForObject("SELECT email FROM app_users WHERE id=?", String.class, userId);
    db.update("DELETE FROM auth_login_attempts WHERE email_hash=?", SecurityConfig.sha256(email));
  }

  @Scheduled(fixedDelayString = "${WEDFLOW_AUTH_RECOVERY_CLEANUP_MS:3600000}")
  public void cleanupExpiredRecoveryData() {
    db.update("DELETE FROM auth_action_tokens WHERE expires_at<CURRENT_TIMESTAMP - INTERVAL '7 days' OR used_at<CURRENT_TIMESTAMP - INTERVAL '7 days'");
    db.update("DELETE FROM auth_recovery_requests WHERE window_started_at<CURRENT_TIMESTAMP - INTERVAL '2 days'");
  }
}
