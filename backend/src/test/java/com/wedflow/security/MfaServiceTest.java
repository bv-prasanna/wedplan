package com.wedflow.security;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
class MfaServiceTest {
  @Test void acceptsCurrentAndAdjacentTotpWindowsAndReturnsMatchedStep()throws Exception{
    byte[] secret="01234567890123456789".getBytes(StandardCharsets.US_ASCII);long step=1_234_567L;
    String code=MfaService.totp(secret,step);
    assertTrue(MfaService.verifyTotp(secret,code,step*30));
    assertTrue(MfaService.verifyTotp(secret,code,(step+1)*30));
    assertEquals(step,MfaService.matchingTotpStep(secret,code,step*30));
    assertFalse(MfaService.verifyTotp(secret,"not-a-code",step*30));
  }
  @Test void rejectsIncorrectTotp()throws Exception{
    byte[] secret="01234567890123456789".getBytes(StandardCharsets.US_ASCII);
    String valid=MfaService.totp(secret,1_000L);String invalid=valid.substring(0,5)+(valid.endsWith("0")?"1":"0");
    assertFalse(MfaService.verifyTotp(secret,invalid,1_000L*30));
  }
}
