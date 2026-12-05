package com.wedflow.audit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
@Component
public class AuditIntegrityMonitor {
  private static final Logger LOG=LoggerFactory.getLogger(AuditIntegrityMonitor.class);
  private final AuditEventService audit;
  public AuditIntegrityMonitor(AuditEventService audit){this.audit=audit;}
  @Scheduled(fixedDelayString="${WEDFLOW_AUDIT_VERIFY_MS:300000}")
  public void verify(){
    try{
      AuditEventService.Integrity result=audit.verifyChain();
      if(!result.valid())LOG.error("security_event=audit_chain_integrity_failure verifiedEvents={} headSequence={}",result.verifiedEvents(),result.headSequence());
    }catch(Exception ex){LOG.error("security_event=audit_chain_verification_unavailable failureType={}",ex.getClass().getSimpleName());}
  }
}
