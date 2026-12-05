package com.wedflow.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BearerFilterTest {
  @AfterEach void clearContext() { SecurityContextHolder.clearContext(); }

  @Test
  void loadsCurrentRoleFromDatabaseAndClearsThreadContextAfterRequest() throws Exception {
    JdbcTemplate db = mock(JdbcTemplate.class);
    UUID user = UUID.randomUUID();
    String token = "a".repeat(64);
    doReturn(List.of(Map.entry(user, "ADMIN"))).when(db)
        .query(anyString(), any(RowMapper.class), eq(SecurityConfig.sha256(token)));
    var request = new MockHttpServletRequest("GET", "/api/v1/admin/summary");
    request.addHeader("Authorization", "Bearer " + token);
    FilterChain chain = (req, res) -> {
      var authentication = SecurityContextHolder.getContext().getAuthentication();
      assertNotNull(authentication);
      assertEquals(user, authentication.getPrincipal());
      assertTrue(authentication.getAuthorities().contains(new SimpleGrantedAuthority("ROLE_ADMIN")));
    };

    new SecurityConfig.BearerFilter(db).doFilter(request, new MockHttpServletResponse(), chain);

    assertNull(SecurityContextHolder.getContext().getAuthentication());
    verify(db).query(contains("JOIN app_users"), any(RowMapper.class), eq(SecurityConfig.sha256(token)));
  }

  @Test
  void revokedOrExpiredTokenDoesNotAuthenticate() throws Exception {
    JdbcTemplate db = mock(JdbcTemplate.class);
    String token = "b".repeat(64);
    doReturn(List.of()).when(db).query(anyString(), any(RowMapper.class), eq(SecurityConfig.sha256(token)));
    var request = new MockHttpServletRequest("GET", "/api/v1/account/me");
    request.addHeader("Authorization", "Bearer " + token);
    FilterChain chain = (req, res) ->
        assertNull(SecurityContextHolder.getContext().getAuthentication());

    new SecurityConfig.BearerFilter(db).doFilter(request, new MockHttpServletResponse(), chain);

    verify(db).query(anyString(), any(RowMapper.class), eq(SecurityConfig.sha256(token)));
  }

  @Test
  void tokenStoreOutageFailsClosedWith503AndNoInternalDetails() throws Exception {
    JdbcTemplate db = mock(JdbcTemplate.class);
    String token = "c".repeat(64);
    doThrow(new DataAccessResourceFailureException("database password secret"))
        .when(db).query(anyString(), any(RowMapper.class), eq(SecurityConfig.sha256(token)));
    var request = new MockHttpServletRequest("GET", "/api/v1/account/me");
    request.addHeader("Authorization", "Bearer " + token);
    request.setAttribute("requestId", "bearer-503");
    var response = new MockHttpServletResponse();

    new SecurityConfig.BearerFilter(db).doFilter(request, response, (req, res) -> fail("chain must stop"));

    assertEquals(503, response.getStatus());
    assertTrue(response.getContentAsString().contains("SERVICE_UNAVAILABLE"));
    assertTrue(response.getContentAsString().contains("bearer-503"));
    assertFalse(response.getContentAsString().contains("database password"));
    assertNull(SecurityContextHolder.getContext().getAuthentication());
  }

  @Test
  void malformedTokenNeverQueriesDatabase() throws Exception {
    JdbcTemplate db = mock(JdbcTemplate.class);
    var request = new MockHttpServletRequest("GET", "/api/v1/account/me");
    request.addHeader("Authorization", "Bearer malformed");
    FilterChain chain = (req, res) ->
        assertNull(SecurityContextHolder.getContext().getAuthentication());

    new SecurityConfig.BearerFilter(db).doFilter(request, new MockHttpServletResponse(), chain);

    verifyNoInteractions(db);
  }
}
