package com.wedflow.security;
import com.wedflow.notification.EmailSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
@Component
public class EmailVerificationEmailDispatcher {
  private static final Logger LOG=LoggerFactory.getLogger(EmailVerificationEmailDispatcher.class);
  private final EmailSender email;
  public EmailVerificationEmailDispatcher(EmailSender email){this.email=email;}
  @Async("passwordRecoveryExecutor")
  public void send(String recipient,String token,String requestId) {
    try {
      email.send(recipient,"Verify your WedFlow email address",
          "A WedFlow account was created using this email address.\n\nYour one-time verification code is: "+token+
          "\nIt expires in 24 hours and can be used only once.\nIf you did not create this account, ignore this email.");
      LOG.info("security_event=email_verification_dispatched requestId={}",requestId);
    } catch(Exception ex) {
      LOG.warn("security_event=email_verification_failed requestId={} failureType={}",requestId,ex.getClass().getSimpleName());
    }
  }
}
