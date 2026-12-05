package com.wedflow.security;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
class EmailVerificationServiceTest {
  @AfterEach void clearSynchronization(){if(TransactionSynchronizationManager.isSynchronizationActive())TransactionSynchronizationManager.clearSynchronization();}
  @Test void storesOnlyVerificationHashAndDispatchesAfterCommit(){
    JdbcTemplate db=mock(JdbcTemplate.class);EmailVerificationEmailDispatcher dispatcher=mock(EmailVerificationEmailDispatcher.class);
    UUID user=UUID.randomUUID();String email="new-member@example.com";
    when(db.queryForObject(anyString(),eq(Boolean.class),anyString())).thenReturn(false);
    doReturn(List.of(false)).when(db).query(startsWith("SELECT email_verified_at"),any(RowMapper.class),eq(user));
    TransactionSynchronizationManager.initSynchronization();
    new EmailVerificationService(db,dispatcher).requestForUser(user,email,"verify-1");
    var sync=TransactionSynchronizationManager.getSynchronizations();assertEquals(1,sync.size());sync.get(0).afterCommit();
    org.mockito.ArgumentCaptor<String> hash=org.mockito.ArgumentCaptor.forClass(String.class);
    verify(db).update(startsWith("INSERT INTO auth_action_tokens"),any(UUID.class),eq(user),hash.capture(),any(Timestamp.class));
    org.mockito.ArgumentCaptor<String> token=org.mockito.ArgumentCaptor.forClass(String.class);
    verify(dispatcher).send(eq(email),token.capture(),eq("verify-1"));
    assertNotEquals(token.getValue(),hash.getValue());assertEquals(SecurityConfig.sha256(token.getValue()),hash.getValue());
  }
  @Test void doesNotCreateTokenForAlreadyVerifiedAccount(){
    JdbcTemplate db=mock(JdbcTemplate.class);when(db.queryForObject(anyString(),eq(Boolean.class),anyString())).thenReturn(false);
    doReturn(List.of(true)).when(db).query(startsWith("SELECT email_verified_at"),any(RowMapper.class),any(UUID.class));
    new EmailVerificationService(db,mock(EmailVerificationEmailDispatcher.class)).requestForUser(UUID.randomUUID(),"verified@example.com","verify-2");
    verify(db,never()).update(startsWith("INSERT INTO auth_action_tokens"),any(Object[].class));
  }
}
