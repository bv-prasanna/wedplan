package com.wedflow.security;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
@Component("stepUpAuthorization")
public class StepUpAuthorization {
  public boolean isRecent(){
    SecurityConfig.SessionDetails details=SecurityConfig.currentSessionDetails();
    return details!=null&&details.mfaVerified()&&details.mfaVerifiedAt()!=null&&
        details.mfaVerifiedAt().isAfter(Instant.now().minus(10,ChronoUnit.MINUTES));
  }
}
