package com.wedflow.audit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
@SpringBootTest
class AuditChainIntegrationTest {
  @Autowired AuditEventService audit;
  @Autowired JdbcTemplate db;
  @Test @Transactional void tamperedCanonicalPayloadIsDetectedAndTransactionRollsBack(){
    AuditEventService.Integrity before=audit.verifyChain();
    audit.record(null,"SECURITY_CHAIN_TEST",null,EventLocation.unavailable("TEST"),200,"audit-chain-test");
    AuditEventService.Integrity appended=audit.verifyChain();
    assertTrue(appended.valid());
    assertEquals(before.headSequence()+1,appended.headSequence());
    db.update("UPDATE audit_events SET canonical_payload=canonical_payload || 'tamper' WHERE chain_sequence=?",appended.headSequence());
    assertFalse(audit.verifyChain().valid());
  }
}
