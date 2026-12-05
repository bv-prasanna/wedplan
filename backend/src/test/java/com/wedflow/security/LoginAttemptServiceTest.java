package com.wedflow.security;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
class LoginAttemptServiceTest {
  private static String key(String email,String client){return SecurityConfig.sha256(email.trim().toLowerCase(java.util.Locale.ROOT)+"|"+SecurityConfig.sha256(client));}
  @Test void blocksOnlyTheEmailAndClientPair(){
    JdbcTemplate db=mock(JdbcTemplate.class);
    when(db.query(anyString(),any(RowMapper.class),anyString())).thenReturn(List.of(true));
    var error=assertThrows(ResponseStatusException.class,()->new LoginAttemptService(db).check("CUSTOMER@example.com","203.0.113.8"));
    assertEquals(429,error.getStatusCode().value());
    assertFalse(error.getReason().contains("CUSTOMER@example.com"));
    verify(db).query(anyString(),any(RowMapper.class),eq(key("customer@example.com","203.0.113.8")));
  }
  @Test void hashesEmailAndClientBeforePersistingFailure(){
    JdbcTemplate db=mock(JdbcTemplate.class);new LoginAttemptService(db).failed("CUSTOMER@example.com","203.0.113.8");
    verify(db).update(anyString(),eq(key("customer@example.com","203.0.113.8")));
  }
  @Test void clearsOnlyTheSuccessfulClientsFailureWindow(){
    JdbcTemplate db=mock(JdbcTemplate.class);new LoginAttemptService(db).succeeded("CUSTOMER@example.com","203.0.113.8");
    verify(db).update(startsWith("DELETE FROM auth_login_attempts"),eq(key("customer@example.com","203.0.113.8")));
  }
  @Test void cleanupRemovesExpiredTokensAndOldLoginWindows(){
    JdbcTemplate db=mock(JdbcTemplate.class);new LoginAttemptService(db).cleanupExpiredAuthenticationState();
    verify(db).update(contains("DELETE FROM auth_tokens"),any(Object[].class));
    verify(db).update(contains("DELETE FROM auth_refresh_tokens"),any(Object[].class));
    verify(db).update(contains("DELETE FROM auth_login_attempts"),any(Object[].class));
  }
}
