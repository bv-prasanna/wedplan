package com.wedflow.api;

import com.wedflow.security.SecurityConfig;
import com.wedflow.security.LoginAttemptService;
import com.wedflow.security.EmailVerificationService;
import com.wedflow.security.SessionTokenService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
  private static final Logger LOG=LoggerFactory.getLogger(AuthController.class);
  private static final int BCRYPT_MAX_PASSWORD_BYTES=72;
  private final JdbcTemplate db;
  private final PasswordEncoder encoder;
  private final LoginAttemptService attempts;
  private final EmailVerificationService verification;
  private final SessionTokenService tokens;
  private final long accessTokenTtlMinutes;
  private final int refreshTokenTtlDays;
  private final String dummyPasswordHash;

  private record LoginUser(UUID id,String passwordHash,String role,Timestamp emailVerifiedAt) {}

  @Autowired
  public AuthController(JdbcTemplate db,PasswordEncoder encoder,LoginAttemptService attempts,
      EmailVerificationService verification,SessionTokenService tokens,
      @Value("${wedflow.security.access-token-ttl-minutes:15}") long accessTokenTtlMinutes,
      @Value("${wedflow.security.refresh-token-ttl-days:14}") int refreshTokenTtlDays) {
    if(accessTokenTtlMinutes<5||accessTokenTtlMinutes>60||refreshTokenTtlDays<1||refreshTokenTtlDays>30)
      throw new IllegalStateException("Access token TTL must be 5–60 minutes and refresh TTL 1–30 days");
    this.db=db;this.encoder=encoder;this.attempts=attempts;this.verification=verification;
    this.tokens=tokens;this.accessTokenTtlMinutes=accessTokenTtlMinutes;this.refreshTokenTtlDays=refreshTokenTtlDays;
    this.dummyPasswordHash=encoder.encode(UUID.randomUUID()+UUID.randomUUID().toString());
  }

  /** Compatibility constructor for focused unit tests. */
  public AuthController(JdbcTemplate db,PasswordEncoder encoder,LoginAttemptService attempts,long ttl) {
    this(db,encoder,attempts,null,null,ttl,14);
  }

  public record Credentials(@NotBlank @Email @Size(max=254) String email,
      @NotBlank @Size(min=12,max=128) String password) {}
  public record TokenResponse(String accessToken,String tokenType,long expiresInSeconds,
      boolean mfaRequired,boolean mfaSetupRequired,String refreshToken) {
    public TokenResponse(String accessToken,String tokenType,long expiresInSeconds) {
      this(accessToken,tokenType,expiresInSeconds,false,false,null);
    }
    public TokenResponse(String accessToken,String tokenType,long expiresInSeconds,boolean mfaRequired,boolean mfaSetupRequired) {
      this(accessToken,tokenType,expiresInSeconds,mfaRequired,mfaSetupRequired,null);
    }
  }
  public record RefreshRequest(@NotBlank @jakarta.validation.constraints.Pattern(regexp="[0-9a-f]{64}") String refreshToken) {}

  private static boolean bcryptCompatible(String password) {
    return password!=null&&password.getBytes(StandardCharsets.UTF_8).length<=BCRYPT_MAX_PASSWORD_BYTES;
  }

  @PostMapping("/register")
  @ResponseStatus(HttpStatus.ACCEPTED)
  @Transactional
  public Map<String,String> register(@Valid @RequestBody Credentials in,HttpServletRequest request) {
    if(!bcryptCompatible(in.password()))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Password must not exceed 72 UTF-8 bytes.");
    UUID id=UUID.randomUUID();
    String email=in.email().trim().toLowerCase(Locale.ROOT);
    int inserted=db.update("""
        INSERT INTO app_users(id,email,password_hash,role)
        VALUES(?,?,?,'CUSTOMER')
        ON CONFLICT(email) DO NOTHING
        """,id,email,encoder.encode(in.password()));
    if(inserted==1&&verification!=null)
      verification.requestForUser(id,email,String.valueOf(request.getAttribute("requestId")));
    return Map.of("message",
        "If this address can be registered, verification instructions will be sent to its email address.");
  }

  /** Compatibility helper for focused unit tests. */
  public Map<String,String> register(Credentials in) { return register(in,null); }

  @PostMapping("/login")
  public TokenResponse login(@Valid @RequestBody Credentials in,HttpServletRequest request) {
    String email=in.email().trim().toLowerCase(Locale.ROOT);
    String requestId=String.valueOf(request.getAttribute("requestId"));
    Object resolved=request.getAttribute("clientAddress");
    String clientAddress=resolved instanceof String value?value:request.getRemoteAddr();
    if(clientAddress==null||clientAddress.isBlank())clientAddress="unknown";
    attempts.check(email,clientAddress);

    List<LoginUser> users=db.query("""
        SELECT id,password_hash,role,email_verified_at
        FROM app_users WHERE email=?
        """,(rs,n)->new LoginUser(rs.getObject("id",UUID.class),rs.getString("password_hash"),
            rs.getString("role"),rs.getTimestamp("email_verified_at")),email);
    String hash=users.isEmpty()?dummyPasswordHash:users.get(0).passwordHash();
    String candidate=bcryptCompatible(in.password())?in.password():"invalid-password-over-bcrypt-byte-limit";
    boolean matches=encoder.matches(candidate,hash);
    if(users.isEmpty()||!bcryptCompatible(in.password())||!matches) {
      attempts.failed(email,clientAddress);
      LOG.warn("security_event=login_failed requestId={} reason=INVALID_CREDENTIALS",requestId);
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid credentials");
    }

    LoginUser user=users.get(0);
    attempts.succeeded(email,clientAddress);
    if(user.emailVerifiedAt()==null) {
      LOG.warn("security_event=login_blocked_unverified_email requestId={}",requestId);
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,"EMAIL_NOT_VERIFIED");
    }

    boolean administrator="ADMIN".equals(user.role())||"SUPER_ADMIN".equals(user.role());
    if(administrator) {
      Boolean enabled=db.query("SELECT enabled_at IS NOT NULL FROM user_mfa WHERE user_id=?",
          (rs,n)->rs.getBoolean(1),user.id()).stream().findFirst().orElse(false);
      if(tokens==null)throw new IllegalStateException("Session token service is unavailable");
      if(!enabled) {
        SessionTokenService.IssuedToken issued=tokens.issue(user.id(),"MFA_SETUP",15,false);
        LOG.info("security_event=admin_mfa_enrollment_required requestId={}",requestId);
        return new TokenResponse(issued.accessToken(),"Bearer",issued.expiresInSeconds(),false,true);
      }
      SessionTokenService.IssuedToken issued=tokens.issue(user.id(),"MFA_CHALLENGE",5,false);
      LOG.info("security_event=admin_mfa_challenge_required requestId={}",requestId);
      return new TokenResponse(issued.accessToken(),"Bearer",issued.expiresInSeconds(),true,false);
    }

    if(tokens==null)throw new IllegalStateException("Session token service is unavailable");
    SessionTokenService.IssuedSession issued=tokens.issueSession(user.id(),accessTokenTtlMinutes,refreshTokenTtlDays,false);
    LOG.info("security_event=login_succeeded requestId={}",requestId);
    return new TokenResponse(issued.accessToken(),"Bearer",issued.expiresInSeconds(),false,false,issued.refreshToken());
  }

  @PostMapping("/refresh")
  public TokenResponse refresh(@Valid @RequestBody RefreshRequest input,HttpServletRequest request) {
    SessionTokenService.IssuedSession issued=tokens.rotate(input.refreshToken(),accessTokenTtlMinutes,refreshTokenTtlDays);
    String requestId=String.valueOf(request.getAttribute("requestId"));
    if(issued==null){
      LOG.warn("security_event=refresh_rejected requestId={}",requestId);
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Session expired or refresh token was already used.");
    }
    LOG.info("security_event=refresh_rotated requestId={}",requestId);
    return new TokenResponse(issued.accessToken(),"Bearer",issued.expiresInSeconds(),false,false,issued.refreshToken());
  }

  @PostMapping("/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @Transactional
  public void logout(@RequestHeader(value="Authorization",required=false) String authorization) {
    if(authorization==null||!authorization.startsWith("Bearer "))
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    UUID user=SecurityConfig.currentUser(),family=SecurityConfig.currentFamilyId();
    db.update("UPDATE auth_tokens SET revoked_at=CURRENT_TIMESTAMP WHERE user_id=? AND (family_id=? OR token_kind IN ('MFA_SETUP','MFA_CHALLENGE'))",user,family);
    db.update("UPDATE auth_refresh_tokens SET revoked_at=CURRENT_TIMESTAMP WHERE user_id=? AND family_id=? AND revoked_at IS NULL",user,family);
  }
}
