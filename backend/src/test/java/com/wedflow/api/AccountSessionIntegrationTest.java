package com.wedflow.api;
import com.wedflow.security.SecurityConfig;
import com.wedflow.security.SessionTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
  @Test void usersCanRevokeTheirOwnSessionsButNotAnotherUsers()throws Exception{
    UUID user=UUID.randomUUID(),other=UUID.randomUUID();
    String email="session-"+user+"@example.com";
    db.update("INSERT INTO app_users(id,email,password_hash,role,email_verified_at) VALUES(?,?,?,'CUSTOMER',CURRENT_TIMESTAMP)",user,email,encoder.encode("Session-Test-Password-2026!"));
    db.update("INSERT INTO app_users(id,email,password_hash,role,email_verified_at) VALUES(?,?,?,'CUSTOMER',CURRENT_TIMESTAMP)",other,"session-"+other+"@example.com",encoder.encode("Session-Test-Password-2026!"));
    try{
      var current=tokens.issue(user,"ACCESS",120,false);
      var secondary=tokens.issue(user,"ACCESS",120,false);
      var foreign=tokens.issue(other,"ACCESS",120,false);
      UUID foreignId=db.queryForObject("SELECT id FROM auth_tokens WHERE token_hash=?",UUID.class,SecurityConfig.sha256(foreign.accessToken()));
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
