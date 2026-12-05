package com.wedflow.api;

import com.wedflow.security.SecurityConfig;
import com.wedflow.security.LoginAttemptService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
  private static final Logger LOG = LoggerFactory.getLogger(AuthController.class);
  // BCrypt uses at most 72 UTF-8 bytes. Reject longer inputs rather than
  // silently accepting distinct passwords that share the same bcrypt prefix.
  private static final int BCRYPT_MAX_PASSWORD_BYTES = 72;

  private final JdbcTemplate db;
  private final PasswordEncoder encoder;
  private final LoginAttemptService attempts;
  private final SecureRandom random = new SecureRandom();
  private final String dummyPasswordHash;
  private final long accessTokenTtlMinutes;

  public AuthController(JdbcTemplate db, PasswordEncoder encoder,
      LoginAttemptService attempts,
      @Value("${wedflow.security.access-token-ttl-minutes:120}") long accessTokenTtlMinutes) {
    if (accessTokenTtlMinutes < 5 || accessTokenTtlMinutes > 1440) {
      throw new IllegalStateException("WEDFLOW_ACCESS_TOKEN_TTL_MINUTES must be between 5 and 1440");
    }
    this.db = db;
    this.encoder = encoder;
    this.attempts = attempts;
    this.accessTokenTtlMinutes = accessTokenTtlMinutes;
    // Perform one bcrypt comparison for unknown accounts too, reducing the
    // account-enumeration timing difference between existing and absent emails.
    this.dummyPasswordHash = encoder.encode(UUID.randomUUID() + UUID.randomUUID().toString());
  }

  public record Credentials(
      @NotBlank @Email @Size(max = 254) String email,
      @NotBlank @Size(min = 12, max = 128) String password) {}
  public record TokenResponse(String accessToken, String tokenType, long expiresInSeconds) {}

  private static boolean bcryptCompatible(String password) {
    return password != null && password.getBytes(StandardCharsets.UTF_8).length <= BCRYPT_MAX_PASSWORD_BYTES;
  }

  @PostMapping("/register")
  @ResponseStatus(HttpStatus.CREATED)
  @Transactional
  public Map<String, String> register(@Valid @RequestBody Credentials in) {
    if (!bcryptCompatible(in.password())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Password must not exceed 72 UTF-8 bytes.");
    }
    UUID id = UUID.randomUUID();
    String email = in.email().trim().toLowerCase(Locale.ROOT);
    try {
      db.update("INSERT INTO app_users(id,email,password_hash,role) VALUES(?,?,?,?)",
          id, email, encoder.encode(in.password()), "CUSTOMER");
    } catch (DuplicateKeyException e) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Account already exists");
    }
    return Map.of("id", id.toString(), "email", email);
  }

  @PostMapping("/login")
  public TokenResponse login(@Valid @RequestBody Credentials in, HttpServletRequest request) {
    String email = in.email().trim().toLowerCase(Locale.ROOT);
    String requestId = String.valueOf(request.getAttribute("requestId"));
    try {
      attempts.check(email);
    } catch (ResponseStatusException blocked) {
      LOG.warn("security_event=login_account_throttled requestId={}", requestId);
      throw blocked;
    }

    var users = db.query("SELECT id,password_hash FROM app_users WHERE email=?",
        (rs, n) -> Map.entry(rs.getObject("id", UUID.class), rs.getString("password_hash")), email);
    String hash = users.isEmpty() ? dummyPasswordHash : users.get(0).getValue();
    String candidate = bcryptCompatible(in.password())
        ? in.password() : "invalid-password-over-bcrypt-byte-limit";
    boolean passwordMatches = encoder.matches(candidate, hash);
    if (users.isEmpty() || !bcryptCompatible(in.password()) || !passwordMatches) {
      attempts.failed(email);
      LOG.warn("security_event=login_failed requestId={} reason=INVALID_CREDENTIALS", requestId);
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
    }

    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String token = HexFormat.of().formatHex(bytes);
    Instant expiresAt = Instant.now().plus(Duration.ofMinutes(accessTokenTtlMinutes));
    db.update("INSERT INTO auth_tokens(id,user_id,token_hash,expires_at) VALUES(?,?,?,?)",
        UUID.randomUUID(), users.get(0).getKey(), SecurityConfig.sha256(token),
        java.sql.Timestamp.from(expiresAt));
    attempts.succeeded(email);
    LOG.info("security_event=login_succeeded requestId={}", requestId);
    return new TokenResponse(token, "Bearer", Duration.ofMinutes(accessTokenTtlMinutes).toSeconds());
  }

  @PostMapping("/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @Transactional
  public void logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
    if (authorization == null || !authorization.startsWith("Bearer ")) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
    db.update("DELETE FROM auth_tokens WHERE token_hash=? AND user_id=?",
        SecurityConfig.sha256(authorization.substring(7)), SecurityConfig.currentUser());
  }
}
