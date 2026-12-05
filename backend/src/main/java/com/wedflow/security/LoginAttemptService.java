package com.wedflow.security;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.server.ResponseStatusException;
import java.util.Locale;
@Service
public class LoginAttemptService {
  private final JdbcTemplate db;
  public LoginAttemptService(JdbcTemplate db){this.db=db;}
  private String key(String email,String clientAddress){
    String canonical=email.trim().toLowerCase(Locale.ROOT);
    return SecurityConfig.sha256(canonical+"|"+SecurityConfig.sha256(clientAddress==null?"unknown":clientAddress));
  }
  public void check(String email,String clientAddress){
    Boolean blocked=db.query("SELECT blocked_until>CURRENT_TIMESTAMP FROM auth_login_attempts WHERE email_hash=?",
        (rs,n)->rs.getBoolean(1),key(email,clientAddress)).stream().findFirst().orElse(false);
    if(Boolean.TRUE.equals(blocked))throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Too many attempts from this client. Please try again later.");
  }
  public void failed(String email,String clientAddress){
    db.update("""
        INSERT INTO auth_login_attempts(email_hash,failed_attempts,window_started_at,blocked_until)
        VALUES (?,1,CURRENT_TIMESTAMP,NULL)
        ON CONFLICT(email_hash) DO UPDATE SET
          failed_attempts=CASE WHEN auth_login_attempts.window_started_at<CURRENT_TIMESTAMP-INTERVAL '15 minutes' THEN 1 ELSE auth_login_attempts.failed_attempts+1 END,
          window_started_at=CASE WHEN auth_login_attempts.window_started_at<CURRENT_TIMESTAMP-INTERVAL '15 minutes' THEN CURRENT_TIMESTAMP ELSE auth_login_attempts.window_started_at END,
          blocked_until=CASE
            WHEN auth_login_attempts.window_started_at<CURRENT_TIMESTAMP-INTERVAL '15 minutes' THEN NULL
            WHEN auth_login_attempts.failed_attempts+1>=5 THEN CURRENT_TIMESTAMP+INTERVAL '15 minutes'
            ELSE auth_login_attempts.blocked_until END
        """,key(email,clientAddress));
  }
  public void succeeded(String email,String clientAddress){
    db.update("DELETE FROM auth_login_attempts WHERE email_hash=?",key(email,clientAddress));
  }
  @Scheduled(fixedDelayString="${WEDFLOW_AUTH_STATE_CLEANUP_MS:3600000}")
  public void cleanupExpiredAuthenticationState(){
    db.update("DELETE FROM auth_tokens WHERE expires_at<CURRENT_TIMESTAMP-INTERVAL '1 day' OR revoked_at<CURRENT_TIMESTAMP-INTERVAL '7 days'");
    db.update("DELETE FROM auth_refresh_tokens WHERE expires_at<CURRENT_TIMESTAMP-INTERVAL '1 day' OR revoked_at<CURRENT_TIMESTAMP-INTERVAL '7 days'");
    db.update("DELETE FROM auth_login_attempts WHERE window_started_at<CURRENT_TIMESTAMP-INTERVAL '2 days'");
  }
}
