package com.wedflow.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PasswordRecoveryServiceTest {
  @AfterEach void clearSynchronization() {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  @Test
  void unknownEmailReturnsWithoutCreatingOrDispatchingRecoveryToken() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    PasswordRecoveryEmailDispatcher dispatcher = mock(PasswordRecoveryEmailDispatcher.class);
    when(db.queryForObject(anyString(), eq(Boolean.class), anyString())).thenReturn(false);
    doReturn(List.of()).when(db).query(startsWith("SELECT id FROM app_users"),
        any(RowMapper.class), anyString());

    new PasswordRecoveryService(db, encoder, dispatcher)
        .requestReset("unknown@example.com", "request-1");

    verify(db, never()).update(startsWith("INSERT INTO auth_action_tokens"), any(Object[].class));
    verifyNoInteractions(dispatcher);
  }

  @Test
  void storesOnlyTokenHashAndDispatchesEmailAfterCommit() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    PasswordRecoveryEmailDispatcher dispatcher = mock(PasswordRecoveryEmailDispatcher.class);
    UUID user = UUID.randomUUID();
    String email = "member@example.com";
    when(db.queryForObject(anyString(), eq(Boolean.class), anyString())).thenReturn(false);
    doReturn(List.of(user)).when(db).query(startsWith("SELECT id FROM app_users"),
        any(RowMapper.class), eq(email));

    TransactionSynchronizationManager.initSynchronization();
    new PasswordRecoveryService(db, encoder, dispatcher).requestReset(email, "request-2");
    var synchronizations = TransactionSynchronizationManager.getSynchronizations();
    assertEquals(1, synchronizations.size());
    synchronizations.get(0).afterCommit();

    org.mockito.ArgumentCaptor<String> hash = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(db).update(startsWith("INSERT INTO auth_action_tokens"),
        any(UUID.class), eq(user), hash.capture(), any(Timestamp.class));
    org.mockito.ArgumentCaptor<String> rawToken = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(dispatcher).send(eq(email), rawToken.capture(), eq("request-2"));
    assertNotEquals(rawToken.getValue(), hash.getValue());
    assertEquals(SecurityConfig.sha256(rawToken.getValue()), hash.getValue());
  }

  @Test
  void resetUsesSingleUseTokenAndRevokesAllExistingSessions() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    PasswordRecoveryEmailDispatcher dispatcher = mock(PasswordRecoveryEmailDispatcher.class);
    UUID user = UUID.randomUUID();
    String token = "a".repeat(64);
    String password = "New-Wedding-Password-2026!";
    doReturn(List.of(user)).when(db).query(contains("SELECT user_id FROM auth_action_tokens"),
        any(RowMapper.class), eq(SecurityConfig.sha256(token)));
    when(encoder.encode(password)).thenReturn("bcrypt-hash");
    when(db.queryForObject(eq("SELECT email FROM app_users WHERE id=?"), eq(String.class), eq(user)))
        .thenReturn("member@example.com");

    new PasswordRecoveryService(db, encoder, dispatcher).reset(token, password);

    verify(db).update("UPDATE app_users SET password_hash=? WHERE id=?", "bcrypt-hash", user);
    verify(db).update(contains("UPDATE auth_action_tokens SET used_at"), eq(user));
    verify(db).update("DELETE FROM auth_tokens WHERE user_id=?", user);
    verify(db).update("DELETE FROM auth_refresh_tokens WHERE user_id=?", user);
    // Login throttles are scoped to email/client pairs and expire automatically.
  }

  @Test
  void replayedResetCodeIsRejectedAfterFirstSuccessfulUse() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    UUID user = UUID.randomUUID();
    String token = "d".repeat(64);
    String password = "New-Wedding-Password-2026!";
    doReturn(List.of(user), List.of()).when(db).query(contains("SELECT user_id FROM auth_action_tokens"),
        any(RowMapper.class), eq(SecurityConfig.sha256(token)));
    when(encoder.encode(password)).thenReturn("bcrypt-hash");
    when(db.queryForObject(eq("SELECT email FROM app_users WHERE id=?"), eq(String.class), eq(user)))
        .thenReturn("member@example.com");
    var service = new PasswordRecoveryService(db, encoder, mock(PasswordRecoveryEmailDispatcher.class));

    service.reset(token, password);
    var replay = assertThrows(ResponseStatusException.class, () -> service.reset(token, password));

    assertEquals(400, replay.getStatusCode().value());
    verify(db, times(2)).query(contains("used_at IS NULL"), any(RowMapper.class), eq(SecurityConfig.sha256(token)));
    verify(db, times(1)).update("DELETE FROM auth_tokens WHERE user_id=?", user);
    verify(db, times(1)).update("DELETE FROM auth_refresh_tokens WHERE user_id=?", user);
  }

  @Test
  void expiredOrMalformedTokenFailsWithoutChangingPassword() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    var service = new PasswordRecoveryService(db, encoder, mock(PasswordRecoveryEmailDispatcher.class));

    var malformed = assertThrows(ResponseStatusException.class,
        () -> service.reset("not-a-token", "New-Wedding-Password-2026!"));
    assertEquals(400, malformed.getStatusCode().value());
    verifyNoInteractions(db);

    doReturn(List.of()).when(db).query(contains("SELECT user_id FROM auth_action_tokens"),
        any(RowMapper.class), anyString());
    var expired = assertThrows(ResponseStatusException.class,
        () -> service.reset("b".repeat(64), "New-Wedding-Password-2026!"));
    assertEquals(400, expired.getStatusCode().value());
    verify(db, never()).update(startsWith("UPDATE app_users"), any(Object[].class));
  }

  @Test
  void resetRejectsBlankAndOverBcryptByteLimitPasswords() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    var service = new PasswordRecoveryService(db, mock(PasswordEncoder.class),
        mock(PasswordRecoveryEmailDispatcher.class));
    assertThrows(ResponseStatusException.class,
        () -> service.reset("e".repeat(64), "            "));
    assertThrows(ResponseStatusException.class,
        () -> service.reset("e".repeat(64), "A".repeat(73)));
    verifyNoInteractions(db);
  }

  @Test
  void recoveryRequestIsThrottledByPseudonymizedEmailKey() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    when(db.queryForObject(anyString(), eq(Boolean.class), eq(SecurityConfig.sha256("member@example.com"))))
        .thenReturn(true);
    var service = new PasswordRecoveryService(db, mock(PasswordEncoder.class),
        mock(PasswordRecoveryEmailDispatcher.class));

    service.requestReset("MEMBER@example.com", "request-3");

    verify(db, never()).query(startsWith("SELECT id FROM app_users"), any(RowMapper.class), anyString());
  }
}
