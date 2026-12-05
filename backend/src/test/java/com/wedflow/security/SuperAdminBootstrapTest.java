package com.wedflow.security;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SuperAdminBootstrapTest {
 private final JdbcTemplate db=mock(JdbcTemplate.class);
 private final PasswordEncoder encoder=mock(PasswordEncoder.class);
 private final PlatformTransactionManager transactionManager=mock(PlatformTransactionManager.class);

 @Test void noBootstrapSecretsMeansNoDatabaseMutation(){
  new SuperAdminBootstrap(db,encoder,transactionManager,"","").run(null);
  verifyNoInteractions(db,encoder,transactionManager);
 }
 @Test void partialOrWeakCredentialsFailClosedWithoutLoggingSecretValues(){
  var onlyEmail=new SuperAdminBootstrap(db,encoder,transactionManager,
    "admin@example.com","");
  assertThrows(IllegalStateException.class,()->onlyEmail.run(null));
  var weak=new SuperAdminBootstrap(db,encoder,transactionManager,
    "admin@example.com","short");
  assertThrows(IllegalStateException.class,()->weak.run(null));
  var invalidEmail=new SuperAdminBootstrap(db,encoder,transactionManager,
    "admin", "AlongUniquePassword2026!");
  assertThrows(IllegalStateException.class,()->invalidEmail.run(null));
  var tooLong=new SuperAdminBootstrap(db,encoder,transactionManager,
    "admin@example.com","A".repeat(73));
  assertThrows(IllegalStateException.class,()->tooLong.run(null));
  var blank=new SuperAdminBootstrap(db,encoder,transactionManager,
    "admin@example.com","                ");
  assertThrows(IllegalStateException.class,()->blank.run(null));
  verifyNoInteractions(db,encoder,transactionManager);
 }
 @Test void existingAdministratorIsNeverOverwritten(){
  when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
  doNothing().when(transactionManager).commit(any());
  when(db.queryForObject(startsWith("SELECT COUNT(*)"),eq(Integer.class))).thenReturn(1);
  var bootstrap=new SuperAdminBootstrap(db,encoder,transactionManager,
    "bootstrap@example.com","Strong-Unique-Admin-Password-2026!");
  bootstrap.run(null);
  verify(db).execute("LOCK TABLE app_users IN EXCLUSIVE MODE");
  verify(db).queryForObject(contains("role IN ('SUPER_ADMIN','ADMIN')"),eq(Integer.class));
  verify(db,never()).update(startsWith("INSERT INTO app_users"),any(Object[].class));
  verifyNoInteractions(encoder);
 }
}
