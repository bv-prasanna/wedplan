package com.wedflow.api;
import com.wedflow.security.SecurityConfig;
import com.wedflow.security.SessionTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringBootTest
@AutoConfigureMockMvc
class AccountSessionIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired PasswordEncoder encoder;
  @Autowired SessionTokenService tokens;
  @Autowired ObjectMapper mapper;
  @Test void refreshRotationAndReplayRevokesTheWholeSessionFamily() {
    UUID user=UUID.randomUUID();
    String email="refresh-"+user+"@example.com";
    db.update("INSERT INTO app_users(id,email,password_hash,role,email_verified_at) VALUES(?,?,?,'CUSTOMER',CURRENT_TIMESTAMP)",user,email,encoder.encode("Refresh-Test-Password-2026!"));
    try {
      var original=tokens.issueSession(user,15,14,false);
      String storedHash=db.queryForObject("SELECT token_hash FROM auth_refresh_tokens WHERE family_id=? AND rotated_at IS NULL",String.class,original.familyId());
      assertEquals(SecurityConfig.sha256(original.refreshToken()),storedHash);
      assertNotEquals(original.refreshToken(),storedHash);
      JsonNode rotated=mapper.readTree(mvc.perform(post("/api/v1/auth/refresh")
          .contentType(MediaType.APPLICATION_JSON)
          .content(mapper.writeValueAsString(java.util.Map.of("refreshToken",original.refreshToken()))))
          .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
      String accessToken=rotated.path("accessToken").asText(),refreshToken=rotated.path("refreshToken").asText();
      assertFalse(refreshToken.isBlank());assertNotEquals(original.refreshToken(),refreshToken);
      mvc.perform(get("/api/v1/account/me").header("Authorization","Bearer "+original.refreshToken()))
          .andExpect(status().isUnauthorized());
      mvc.perform(get("/api/v1/account/sessions").header("Authorization","Bearer "+accessToken))
          .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
      mvc.perform(get("/api/v1/account/me").header("Authorization","Bearer "+original.accessToken()))
          .andExpect(status().isUnauthorized());
      mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
          .content(mapper.writeValueAsString(java.util.Map.of("refreshToken",original.refreshToken()))))
          .andExpect(status().isUnauthorized());
      mvc.perform(get("/api/v1/account/me").header("Authorization","Bearer "+accessToken))
          .andExpect(status().isUnauthorized());
    } finally {
      db.update("DELETE FROM auth_refresh_tokens WHERE user_id=?",user);
      db.update("DELETE FROM auth_tokens WHERE user_id=?",user);
      db.update("DELETE FROM app_users WHERE id=?",user);
    }
  }

  @Test void usersCanRevokeTheirOwnSessionsButNotAnotherUsers()throws Exception{
    UUID user=UUID.randomUUID(),other=UUID.randomUUID();
    String email="session-"+user+"@example.com";
    db.update("INSERT INTO app_users(id,email,password_hash,role,email_verified_at) VALUES(?,?,?,'CUSTOMER',CURRENT_TIMESTAMP)",user,email,encoder.encode("Session-Test-Password-2026!"));
    db.update("INSERT INTO app_users(id,email,password_hash,role,email_verified_at) VALUES(?,?,?,'CUSTOMER',CURRENT_TIMESTAMP)",other,"session-"+other+"@example.com",encoder.encode("Session-Test-Password-2026!"));
    try{
      var current=tokens.issueSession(user,15,14,false);
      var secondary=tokens.issueSession(user,15,14,false);
      var foreign=tokens.issueSession(other,15,14,false);
      UUID foreignId=foreign.familyId();
      mvc.perform(get("/api/v1/account/sessions").header("Authorization","Bearer "+current.accessToken()))
          .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
      mvc.perform(delete("/api/v1/account/sessions/"+foreignId).header("Authorization","Bearer "+current.accessToken()))
          .andExpect(status().isNotFound());
      mvc.perform(post("/api/v1/account/sessions/revoke-others").header("Authorization","Bearer "+current.accessToken()))
          .andExpect(status().isNoContent());
      mvc.perform(get("/api/v1/account/me").header("Authorization","Bearer "+secondary.accessToken()))
          .andExpect(status().isUnauthorized());
      mvc.perform(get("/api/v1/account/me").header("Authorization","Bearer "+foreign.accessToken()))
          .andExpect(status().isOk());
    }finally{
      db.update("DELETE FROM auth_tokens WHERE user_id IN (?,?)",user,other);
      db.update("DELETE FROM app_users WHERE id IN (?,?)",user,other);
    }
  }
}
