package com.wedflow.api;

import com.wedflow.security.LoginAttemptService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthControllerSecurityTest {
  @Test
  void registrationRejectsBcryptPasswordsLongerThan72Utf8Bytes() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    when(encoder.encode(anyString())).thenReturn("dummy-bcrypt-hash");
    var controller = new AuthController(db, encoder, new LoginAttemptService(db), 120);
    var request = new AuthController.Credentials("user@example.com", "a".repeat(73));

    var error = assertThrows(ResponseStatusException.class, () -> controller.register(request));

    assertEquals(400, error.getStatusCode().value());
    verify(db, never()).update(anyString(), any(Object[].class));
    verify(encoder, never()).encode("a".repeat(73));
  }

  @Test
  void loginPerformsBcryptComparisonForUnknownAccountsAndReturnsGeneric401() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    when(encoder.encode(anyString())).thenReturn("dummy-bcrypt-hash");
    when(db.query(startsWith("SELECT blocked_until"), any(RowMapper.class), anyString()))
        .thenReturn(List.of(false));
    doReturn(List.of()).when(db).query(startsWith("SELECT id,password_hash"),
        any(RowMapper.class), anyString());
    when(encoder.matches(anyString(), eq("dummy-bcrypt-hash"))).thenReturn(false);
    var controller = new AuthController(db, encoder, new LoginAttemptService(db), 120);
    var request = new AuthController.Credentials("unknown@example.com", "long-enough-password");
    var servletRequest = new org.springframework.mock.web.MockHttpServletRequest();
    servletRequest.setAttribute("requestId", "auth-test");

    var error = assertThrows(ResponseStatusException.class,
        () -> controller.login(request, servletRequest));

    assertEquals(401, error.getStatusCode().value());
    assertEquals("Invalid credentials", error.getReason());
    verify(encoder).matches(anyString(), eq("dummy-bcrypt-hash"));
  }

  @Test
  void accessTokenLifetimeIsConfigurableAndBounded() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    when(encoder.encode(anyString())).thenReturn("dummy-bcrypt-hash");
    assertThrows(IllegalStateException.class,
        () -> new AuthController(db, encoder, new LoginAttemptService(db), 1));
    assertThrows(IllegalStateException.class,
        () -> new AuthController(db, encoder, new LoginAttemptService(db), 1441));
  }
}
