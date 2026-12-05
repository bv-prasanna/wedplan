package com.wedflow.audit;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
@RestController
@RequestMapping("/api/v1/admin/audit")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AuditIntegrityController {
  private final AuditEventService audit;
  public AuditIntegrityController(AuditEventService audit){this.audit=audit;}
  @GetMapping("/integrity") public AuditEventService.Integrity integrity(){return audit.verifyChain();}
}
