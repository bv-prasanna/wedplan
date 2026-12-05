package com.wedflow.security;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringBootTest(properties={"WEDFLOW_AUTH_RATE_LIMIT_PER_MINUTE=1000","WEDFLOW_MFA_ENCRYPTION_KEY=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="})
@AutoConfigureMockMvc
class AdminMfaIntegrationTest {
  @Autowired MockMvc mvc;@Autowired JdbcTemplate db;@Autowired ObjectMapper mapper;@Autowired PasswordEncoder encoder;
  @Test void administratorMustEnrollAndVerifyTotpBeforeAdminApis()throws Exception{
    UUID user=UUID.randomUUID();String email="mfa-"+user+"@example.com",password="Wedding-Admin-Password-2026!";
    db.update("INSERT INTO app_users(id,email,password_hash,role,email_verified_at) VALUES(?,?,?,'ADMIN',CURRENT_TIMESTAMP)",user,email,encoder.encode(password));
    try{
      JsonNode login=mapper.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
          .content(mapper.writeValueAsString(Map.of("email",email,"password",password))))
          .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
      assertTrue(login.path("mfaSetupRequired").asBoolean());String setup=login.path("accessToken").asText();
      mvc.perform(get("/api/v1/admin/summary").header("Authorization","Bearer "+setup)).andExpect(status().isForbidden());
      JsonNode enrollment=mapper.readTree(mvc.perform(post("/api/v1/account/mfa/enroll").header("Authorization","Bearer "+setup))
          .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
      byte[] secret=decodeBase32(enrollment.path("secret").asText());String setupCode=MfaService.totp(secret,Instant.now().getEpochSecond()/30);
      JsonNode confirmed=mapper.readTree(mvc.perform(post("/api/v1/account/mfa/confirm").header("Authorization","Bearer "+setup)
          .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("code",setupCode))))
          .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
      assertEquals(10,confirmed.path("recoveryCodes").size());
      mvc.perform(get("/api/v1/admin/summary").header("Authorization","Bearer "+confirmed.path("accessToken").asText())).andExpect(status().isOk());
      JsonNode challenge=mapper.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
          .content(mapper.writeValueAsString(Map.of("email",email,"password",password))))
          .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
      assertTrue(challenge.path("mfaRequired").asBoolean());String challengeToken=challenge.path("accessToken").asText();
      mvc.perform(get("/api/v1/admin/summary").header("Authorization","Bearer "+challengeToken)).andExpect(status().isForbidden());
      String challengeCode=MfaService.totp(secret,Instant.now().getEpochSecond()/30+1);
      JsonNode verified=mapper.readTree(mvc.perform(post("/api/v1/auth/mfa/verify").header("Authorization","Bearer "+challengeToken)
          .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("code",challengeCode))))
          .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
      mvc.perform(get("/api/v1/admin/summary").header("Authorization","Bearer "+verified.path("accessToken").asText())).andExpect(status().isOk());

      String recoveryCode=confirmed.path("recoveryCodes").get(0).asText();
      JsonNode replayChallenge=mapper.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
          .content(mapper.writeValueAsString(Map.of("email",email,"password",password))))
          .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
      String replayToken=replayChallenge.path("accessToken").asText();
      mvc.perform(post("/api/v1/auth/mfa/verify").header("Authorization","Bearer "+replayToken)
          .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("code",challengeCode))))
          .andExpect(status().isUnauthorized());
      mvc.perform(post("/api/v1/auth/mfa/verify").header("Authorization","Bearer "+replayToken)
          .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("code",recoveryCode))))
          .andExpect(status().isOk());

      JsonNode recoveryReplay=mapper.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
          .content(mapper.writeValueAsString(Map.of("email",email,"password",password))))
          .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
      mvc.perform(post("/api/v1/auth/mfa/verify").header("Authorization","Bearer "+recoveryReplay.path("accessToken").asText())
          .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("code",recoveryCode))))
          .andExpect(status().isUnauthorized());
    }finally{
      db.update("DELETE FROM auth_tokens WHERE user_id=?",user);db.update("DELETE FROM user_mfa_recovery_codes WHERE user_id=?",user);
      db.update("DELETE FROM user_mfa WHERE user_id=?",user);db.update("DELETE FROM app_users WHERE id=?",user);
    }
  }
  private static byte[] decodeBase32(String value){
    String alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();int buffer=0,bits=0;
    for(char ch:value.toCharArray()){buffer=(buffer<<5)|alphabet.indexOf(ch);bits+=5;if(bits>=8){out.write((buffer>>(bits-8))&255);bits-=8;}}
    return out.toByteArray();
  }
}
