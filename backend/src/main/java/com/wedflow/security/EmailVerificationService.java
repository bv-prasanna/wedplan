package com.wedflow.security;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
@Service
public class EmailVerificationService {
  private static final Logger LOG=LoggerFactory.getLogger(EmailVerificationService.class);
  private static final String THROTTLE="""
      INSERT INTO email_verification_requests(email_hash,window_started_at,request_count,blocked_until)
      VALUES (?,CURRENT_TIMESTAMP,1,NULL)
      ON CONFLICT(email_hash) DO UPDATE SET
        request_count=CASE WHEN email_verification_requests.window_started_at<CURRENT_TIMESTAMP-INTERVAL '1 hour' THEN 1 ELSE email_verification_requests.request_count+1 END,
        window_started_at=CASE WHEN email_verification_requests.window_started_at<CURRENT_TIMESTAMP-INTERVAL '1 hour' THEN CURRENT_TIMESTAMP ELSE email_verification_requests.window_started_at END,
        blocked_until=CASE
          WHEN email_verification_requests.blocked_until>CURRENT_TIMESTAMP THEN email_verification_requests.blocked_until
          WHEN email_verification_requests.window_started_at<CURRENT_TIMESTAMP-INTERVAL '1 hour' THEN NULL
          WHEN email_verification_requests.request_count+1>3 THEN CURRENT_TIMESTAMP+INTERVAL '1 hour'
          ELSE email_verification_requests.blocked_until END
      RETURNING (blocked_until IS NOT NULL AND blocked_until>CURRENT_TIMESTAMP)
      """;
  private final JdbcTemplate db;
  private final EmailVerificationEmailDispatcher dispatcher;
  private final SecureRandom random=new SecureRandom();
  public EmailVerificationService(JdbcTemplate db,EmailVerificationEmailDispatcher dispatcher){this.db=db;this.dispatcher=dispatcher;}
  private boolean throttled(String email,String requestId) {
    Boolean blocked=db.queryForObject(THROTTLE,Boolean.class,SecurityConfig.sha256(email));
    if(Boolean.TRUE.equals(blocked)){LOG.warn("security_event=email_verification_throttled requestId={}",requestId);return true;}
    return false;
  }
  @Transactional public void requestForUser(UUID userId,String suppliedEmail,String requestId) {
    String email=suppliedEmail.trim().toLowerCase(Locale.ROOT);
    if(!throttled(email,requestId))issue(userId,email,requestId);
  }
  @Transactional public void requestForEmail(String suppliedEmail,String requestId) {
    String email=suppliedEmail.trim().toLowerCase(Locale.ROOT);
    if(throttled(email,requestId))return;
    List<UUID> users=db.query("SELECT id FROM app_users WHERE email=?",(rs,n)->rs.getObject(1,UUID.class),email);
    if(!users.isEmpty())issue(users.get(0),email,requestId);
  }
  private void issue(UUID userId,String email,String requestId) {
    Boolean verified=db.query("SELECT email_verified_at IS NOT NULL FROM app_users WHERE id=?",
        (rs,n)->rs.getBoolean(1),userId).stream().findFirst().orElse(true);
    if(verified)return;
    byte[] bytes=new byte[32];random.nextBytes(bytes);
    String token=HexFormat.of().formatHex(bytes);
    db.update("UPDATE auth_action_tokens SET used_at=CURRENT_TIMESTAMP WHERE user_id=? AND purpose='EMAIL_VERIFY' AND used_at IS NULL",userId);
    db.update("INSERT INTO auth_action_tokens(id,user_id,token_hash,purpose,expires_at) VALUES(?,?,?,'EMAIL_VERIFY',?)",
        UUID.randomUUID(),userId,SecurityConfig.sha256(token),Timestamp.from(Instant.now().plus(24,ChronoUnit.HOURS)));
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
      @Override public void afterCommit(){
        try{dispatcher.send(email,token,requestId);}
        catch(TaskRejectedException ex){LOG.warn("security_event=email_verification_dispatch_queue_full requestId={}",requestId);}
      }
    });
  }
  @Transactional public void verify(String token) {
    if(token==null||!token.matches("[0-9a-f]{64}"))
      throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"The verification code is invalid or expired.");
    List<UUID> users=db.query("""
        SELECT user_id FROM auth_action_tokens WHERE token_hash=? AND purpose='EMAIL_VERIFY'
          AND used_at IS NULL AND expires_at>CURRENT_TIMESTAMP FOR UPDATE
        """,(rs,n)->rs.getObject(1,UUID.class),SecurityConfig.sha256(token));
    if(users.isEmpty())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"The verification code is invalid or expired.");
    UUID userId=users.get(0);
    db.update("UPDATE app_users SET email_verified_at=COALESCE(email_verified_at,CURRENT_TIMESTAMP) WHERE id=?",userId);
    db.update("UPDATE auth_action_tokens SET used_at=CURRENT_TIMESTAMP WHERE user_id=? AND purpose='EMAIL_VERIFY' AND used_at IS NULL",userId);
  }
  @Scheduled(fixedDelayString="${WEDFLOW_EMAIL_VERIFICATION_CLEANUP_MS:3600000}")
  public void cleanup(){db.update("DELETE FROM email_verification_requests WHERE window_started_at<CURRENT_TIMESTAMP-INTERVAL '2 days'");}
}
