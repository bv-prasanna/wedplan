package com.wedflow.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "WEDFLOW_AUTH_RATE_LIMIT_PER_MINUTE=1000")
@AutoConfigureMockMvc
class SecurityApiIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired ObjectMapper mapper;

  @Test
  void anonymousAdminRequestReturns401WithRequestAndCorrelationReferences() throws Exception {
    mvc.perform(get("/api/v1/admin/summary"))
        .andExpect(status().isUnauthorized())
        .andExpect(header().exists("X-Request-ID"))
        .andExpect(header().exists("X-Correlation-ID"))
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().string("WWW-Authenticate", "Bearer"))
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
        .andExpect(jsonPath("$.status").value(401))
        .andExpect(jsonPath("$.requestId").isNotEmpty());
  }

  @Test
  void livenessProbeIsPublicAndCarriesCorrelationReference() throws Exception {
    mvc.perform(get("/actuator/health/liveness"))
        .andExpect(status().isOk())
        .andExpect(header().exists("X-Request-ID"))
        .andExpect(header().exists("X-Correlation-ID"));
  }

  @Test
  void authenticatedCustomerCannotCallAdministratorEndpoint() throws Exception {
    String email = "security-" + UUID.randomUUID() + "@example.com";
    String password = "Wedding-Security-2026!";
    try {
      mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
              .content(mapper.writeValueAsString(java.util.Map.of("email", email, "password", password))))
          .andExpect(status().isAccepted());

      db.update("UPDATE app_users SET email_verified_at=CURRENT_TIMESTAMP WHERE email=?",email);

      String tokenBody = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
              .content(mapper.writeValueAsString(java.util.Map.of("email", email, "password", password))))
          .andExpect(status().isOk())
          .andExpect(header().string("Cache-Control", "no-store"))
          .andReturn().getResponse().getContentAsString();
      JsonNode token = mapper.readTree(tokenBody);

      mvc.perform(get("/api/v1/admin/summary")
              .header("Authorization", "Bearer " + token.path("accessToken").asText()))
          .andExpect(status().isForbidden())
          .andExpect(header().exists("X-Correlation-ID"))
          .andExpect(header().string("Cache-Control", "no-store"))
          .andExpect(jsonPath("$.code").value("FORBIDDEN"))
          .andExpect(jsonPath("$.status").value(403));
    } finally {
      db.update("DELETE FROM auth_tokens WHERE user_id IN (SELECT id FROM app_users WHERE email=?)", email);
      db.update("DELETE FROM app_users WHERE email=?", email);
      db.update("DELETE FROM auth_login_attempts WHERE email_hash=?", SecurityConfig.sha256(email));
    }
  }

  @Test
  void newRegistrationCannotSignInUntilEmailIsVerified() throws Exception {
    String email="unverified-"+UUID.randomUUID()+"@example.com";
    String password="Wedding-Security-2026!";
    try {
      mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
              .content(mapper.writeValueAsString(java.util.Map.of("email",email,"password",password))))
          .andExpect(status().isAccepted());
      mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
              .content(mapper.writeValueAsString(java.util.Map.of("email",email,"password",password))))
          .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
      mvc.perform(post("/api/v1/auth/email-verification/request").contentType(MediaType.APPLICATION_JSON)
              .content(mapper.writeValueAsString(java.util.Map.of("email",email))))
          .andExpect(status().isAccepted()).andExpect(jsonPath("$.message").value(
              "If the account exists and needs verification, instructions will be sent to its email address."));
    } finally {
      db.update("DELETE FROM auth_action_tokens WHERE user_id IN (SELECT id FROM app_users WHERE email=?)",email);
      db.update("DELETE FROM app_users WHERE email=?",email);
    }
  }

  @Test
  void passwordResetRequestDoesNotRevealWhetherEmailExists() throws Exception {
    String unknown = "not-registered-" + UUID.randomUUID() + "@example.com";
    mvc.perform(post("/api/v1/auth/password-reset/request")
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(java.util.Map.of("email", unknown))))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.message").value(
            "If the account exists, a password reset code will be sent to its email address."));
  }

  @Test
  void invalidBearerTokenDoesNotBecomeAuthenticated() throws Exception {
    mvc.perform(get("/api/v1/account/me").header("Authorization", "Bearer " + "z".repeat(64)))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
        .andExpect(header().exists("X-Correlation-ID"));
  }
}
