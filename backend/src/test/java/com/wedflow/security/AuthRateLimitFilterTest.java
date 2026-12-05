package com.wedflow.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthRateLimitFilterTest {
  private AuthRateLimitFilter filter(JdbcTemplate db, String trusted) {
    return new AuthRateLimitFilter(db, new ObjectMapper(), 5, trusted);
  }

  @Test
  void rateLimitsLoginWithHashedRemoteAddressAndSafeRetryResponse() throws Exception {
    JdbcTemplate db = mock(JdbcTemplate.class);
    when(db.queryForObject(anyString(), eq(Boolean.class), eq("/api/v1/auth/login"),
        eq(SecurityConfig.sha256("198.51.100.7")), eq(5))).thenReturn(true);
    var filter = filter(db, "");
    var request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
    request.setRemoteAddr("198.51.100.7");
    request.setAttribute("requestId", "request-123");
    var response = new MockHttpServletResponse();

    filter.doFilter(request, response, new MockFilterChain());

    assertEquals(429, response.getStatus());
    assertEquals("60", response.getHeader("Retry-After"));
    assertEquals("no-store", response.getHeader("Cache-Control"));
    assertTrue(response.getContentAsString().contains("\"code\":\"RATE_LIMITED\""));
    assertTrue(response.getContentAsString().contains("request-123"));
    verify(db).queryForObject(anyString(), eq(Boolean.class), eq("/api/v1/auth/login"),
        eq(SecurityConfig.sha256("198.51.100.7")), eq(5));
  }

  @Test
  void failsClosedWhenRateLimitStorageIsUnavailable() throws Exception {
    JdbcTemplate db = mock(JdbcTemplate.class);
    when(db.queryForObject(anyString(), eq(Boolean.class), anyString(), anyString(), anyInt()))
        .thenThrow(new DataAccessResourceFailureException("database secret details"));
    var request = new MockHttpServletRequest("POST", "/api/v1/auth/register");
    request.setRemoteAddr("198.51.100.8");
    request.setAttribute("requestId", "request-503");
    var response = new MockHttpServletResponse();

    filter(db, "").doFilter(request, response, new MockFilterChain());

    assertEquals(503, response.getStatus());
    assertTrue(response.getContentAsString().contains("SERVICE_UNAVAILABLE"));
    assertFalse(response.getContentAsString().contains("database secret"));
  }

  @Test
  void ignoresSpoofedForwardedForFromUntrustedClient() {
    var request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
    request.setRemoteAddr("198.51.100.7");
    request.addHeader("X-Forwarded-For", "203.0.113.44");
    assertEquals("198.51.100.7", filter(mock(JdbcTemplate.class), "").clientAddress(request));
  }

  @Test
  void resolvesNearestUntrustedAddressOnlyBehindConfiguredProxy() {
    var request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
    request.setRemoteAddr("10.0.0.1");
    request.addHeader("X-Forwarded-For", "203.0.113.44, 198.51.100.7, 10.0.0.2");
    assertEquals("198.51.100.7",
        filter(mock(JdbcTemplate.class), "10.0.0.1,10.0.0.2").clientAddress(request));
  }

  @Test
  void onlyAuthenticationMutationsAreRateLimited() {
    var filter = filter(mock(JdbcTemplate.class), "");
    assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("POST", "/api/v1/auth/login")));
    assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("POST", "/api/v1/auth/register")));
    assertTrue(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/api/v1/auth/login")));
    assertTrue(filter.shouldNotFilter(new MockHttpServletRequest("POST", "/api/v1/weddings")));
  }

  @Test
  void rejectsInvalidTrustedProxyConfiguration() {
    assertThrows(IllegalStateException.class,
        () -> new AuthRateLimitFilter(mock(JdbcTemplate.class), new ObjectMapper(), 20, "10.0.0.0/8"));
  }

  @Test
  void rejectsInvalidRateLimitConfiguration() {
    assertThrows(IllegalStateException.class,
        () -> new AuthRateLimitFilter(mock(JdbcTemplate.class), new ObjectMapper(), 2, ""));
  }
}


  @Test
  void appliesStricterFivePerMinuteLimitToMfaChallenges() throws Exception {
    JdbcTemplate db=mock(JdbcTemplate.class);
    String route="/api/v1/auth/mfa/verify",address="198.51.100.9";
    when(db.queryForObject(anyString(),eq(Boolean.class),eq(route),eq(SecurityConfig.sha256(address)),eq(5)))
        .thenReturn(false);
    var filter=new AuthRateLimitFilter(db,new ObjectMapper(),20,"");
    var request=new MockHttpServletRequest("POST",route);request.setRemoteAddr(address);
    var response=new MockHttpServletResponse();
    filter.doFilter(request,response,new MockFilterChain());
    assertEquals(200,response.getStatus());
    verify(db).queryForObject(anyString(),eq(Boolean.class),eq(route),eq(SecurityConfig.sha256(address)),eq(5));
  }
