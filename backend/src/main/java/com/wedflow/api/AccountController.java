package com.wedflow.api;
import com.wedflow.security.SecurityConfig;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
@RestController
@RequestMapping("/api/v1/account")
public class AccountController {
  private final JdbcTemplate db;
  public AccountController(JdbcTemplate db){this.db=db;}
  public record Profile(UUID id,String email,String role){}
  public record Session(UUID id,OffsetDateTime createdAt,OffsetDateTime lastUsedAt,OffsetDateTime expiresAt,boolean current){}
  @GetMapping("/me") public Profile me(){
    return db.queryForObject("SELECT id,email,role FROM app_users WHERE id=?",
        (rs,n)->new Profile(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3)),SecurityConfig.currentUser());
  }
  @GetMapping("/sessions") public List<Session> sessions(){
    UUID user=SecurityConfig.currentUser(),current=SecurityConfig.currentTokenId();
    return db.query("""
        SELECT id,created_at,last_used_at,expires_at FROM auth_tokens
        WHERE user_id=? AND token_kind='ACCESS' AND expires_at>CURRENT_TIMESTAMP
          AND last_used_at>CURRENT_TIMESTAMP-INTERVAL '30 minutes'
        ORDER BY last_used_at DESC
        """,(rs,n)->new Session(rs.getObject(1,UUID.class),rs.getObject(2,OffsetDateTime.class),
            rs.getObject(3,OffsetDateTime.class),rs.getObject(4,OffsetDateTime.class),
            rs.getObject(1,UUID.class).equals(current)),user);
  }
  @DeleteMapping("/sessions/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
  public void revokeSession(@PathVariable UUID id){
    int removed=db.update("DELETE FROM auth_tokens WHERE id=? AND user_id=?",id,SecurityConfig.currentUser());
    if(removed!=1)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Session not found.");
  }
  @PostMapping("/sessions/revoke-others") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
  public void revokeOtherSessions(){
    db.update("DELETE FROM auth_tokens WHERE user_id=? AND id<>?",SecurityConfig.currentUser(),SecurityConfig.currentTokenId());
  }
  @PostMapping("/logout-all") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
  public void logoutAll(){db.update("DELETE FROM auth_tokens WHERE user_id=?",SecurityConfig.currentUser());}
}
