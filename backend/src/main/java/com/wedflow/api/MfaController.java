package com.wedflow.api;
import com.wedflow.security.MfaService;
import com.wedflow.security.SecurityConfig;
import com.wedflow.security.SessionTokenService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
@RestController
public class MfaController {
  public record Code(@NotBlank @Size(min=6,max=24) String code) {}
  public record AccessResponse(String accessToken,String refreshToken,String tokenType,long expiresInSeconds) {}
  public record EnrollmentConfirmation(String accessToken,String refreshToken,String tokenType,long expiresInSeconds,List<String> recoveryCodes) {}
  private final MfaService mfa;private final SessionTokenService tokens;private final JdbcTemplate db;private final long ttl;private final int refreshDays;
  public MfaController(MfaService mfa,SessionTokenService tokens,JdbcTemplate db,
      @Value("${wedflow.security.access-token-ttl-minutes:15}") long ttl,
      @Value("${wedflow.security.refresh-token-ttl-days:14}") int refreshDays){this.mfa=mfa;this.tokens=tokens;this.db=db;this.ttl=ttl;this.refreshDays=refreshDays;}
  @PostMapping("/api/v1/account/mfa/enroll") @PreAuthorize("hasRole('MFA_SETUP')")
  public MfaService.Enrollment enroll(){return mfa.beginEnrollment(SecurityConfig.currentUser());}
  @PostMapping("/api/v1/account/mfa/confirm") @PreAuthorize("hasRole('MFA_SETUP')") @Transactional
  public EnrollmentConfirmation confirm(@Valid @RequestBody Code input){
    UUID user=SecurityConfig.currentUser();List<String> recovery=mfa.confirmEnrollment(user,input.code());
    SessionTokenService.IssuedSession issued=tokens.issueSession(user,ttl,refreshDays,true);
    return new EnrollmentConfirmation(issued.accessToken(),issued.refreshToken(),"Bearer",issued.expiresInSeconds(),recovery);
  }
  @PostMapping("/api/v1/auth/mfa/verify") @PreAuthorize("hasRole('MFA_CHALLENGE')") @Transactional
  public AccessResponse verify(@Valid @RequestBody Code input,@RequestHeader(value="Authorization",required=false) String authorization){
    UUID user=SecurityConfig.currentUser();
    if(!mfa.verifyAndConsume(user,input.code()))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"The authenticator code is invalid.");
    if(authorization==null||!authorization.startsWith("Bearer "))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    String raw=authorization.substring(7);if(!raw.matches("[0-9a-f]{64}"))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    db.update("DELETE FROM auth_tokens WHERE token_hash=? AND user_id=? AND token_kind='MFA_CHALLENGE'",SecurityConfig.sha256(raw),user);
    SessionTokenService.IssuedSession issued=tokens.issueSession(user,ttl,refreshDays,true);
    return new AccessResponse(issued.accessToken(),issued.refreshToken(),"Bearer",issued.expiresInSeconds());
  }
  @PostMapping("/api/v1/auth/mfa/step-up") @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')") @Transactional
  public Map<String,Object> stepUp(@Valid @RequestBody Code input){
    UUID user=SecurityConfig.currentUser();
    if(!mfa.verifyAndConsume(user,input.code()))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"The authenticator code is invalid.");
    int changed=db.update("""
        UPDATE auth_tokens SET mfa_verified_at=CURRENT_TIMESTAMP
        WHERE id=? AND user_id=? AND token_kind='ACCESS' AND mfa_verified=TRUE
        """,SecurityConfig.currentTokenId(),user);
    if(changed!=1)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    return Map.of("verified",true,"validForSeconds",600);
  }
}
