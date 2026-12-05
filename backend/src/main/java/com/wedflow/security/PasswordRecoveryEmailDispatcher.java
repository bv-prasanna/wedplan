package com.wedflow.security;

import com.wedflow.notification.EmailSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Component
public class PasswordRecoveryEmailDispatcher {
  private static final Logger LOG = LoggerFactory.getLogger(PasswordRecoveryEmailDispatcher.class);
  private final EmailSender email;

  public PasswordRecoveryEmailDispatcher(EmailSender email) {
    this.email = email;
  }

  @Async("passwordRecoveryExecutor")
  public void send(String recipient, String token, String requestId) {
    try {
      email.send(recipient, "Reset your WedFlow password",
          "A password reset was requested for your WedFlow account.\n\n"
          + "Your one-time reset code is: " + token + "\n"
          + "It expires in 20 minutes and can be used only once.\n"
          + "If you did not request this, ignore this email. Your current password remains unchanged.");
      LOG.info("security_event=password_reset_email_dispatched requestId={}", requestId);
    } catch (Exception ex) {
      // Do not log the recipient, token, message body, provider response or API key.
      LOG.warn("security_event=password_reset_email_failed requestId={} failureType={}",
          requestId, ex.getClass().getSimpleName());
    }
  }
}
