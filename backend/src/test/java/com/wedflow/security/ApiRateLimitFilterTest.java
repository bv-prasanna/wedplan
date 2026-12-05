package com.wedflow.security;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
class ApiRateLimitFilterTest {
  private ApiRateLimitFilter filter(JdbcTemplate db,AuthRateLimitFilter resolver){return new ApiRateLimitFilter(db,new ObjectMapper(),resolver,10,10);}
  @Test void throttlesOverLimitRequestsWithRetryAfter()throws Exception{
    JdbcTemplate db=mock(JdbcTemplate.class);AuthRateLimitFilter resolver=spy(new AuthRateLimitFilter(db,new ObjectMapper(),20,""));
    doReturn("203.0.113.9").when(resolver).clientAddress(any());
    when(db.queryForObject(anyString(),eq(Boolean.class),any(Object[].class))).thenReturn(true);
    var req=new MockHttpServletRequest("GET","/api/v1/weddings/123");req.setAttribute("requestId","api-limit-test");
    var res=new MockHttpServletResponse();filter(db,resolver).doFilter(req,res,(q,s)->fail("request should be throttled"));
    assertEquals(429,res.getStatus());assertEquals("60",res.getHeader("Retry-After"));assertTrue(res.getContentAsString().contains("RATE_LIMITED"));
  }
  @Test void failsClosedWhenRateLimitStoreIsUnavailable()throws Exception{
    JdbcTemplate db=mock(JdbcTemplate.class);AuthRateLimitFilter resolver=spy(new AuthRateLimitFilter(db,new ObjectMapper(),20,""));
    doReturn("203.0.113.9").when(resolver).clientAddress(any());
    doThrow(new DataAccessResourceFailureException("database secret")).when(db).queryForObject(anyString(),eq(Boolean.class),any(Object[].class));
    var req=new MockHttpServletRequest("POST","/api/v1/weddings");var res=new MockHttpServletResponse();
    filter(db,resolver).doFilter(req,res,(q,s)->fail("request must fail closed"));
    assertEquals(503,res.getStatus());assertFalse(res.getContentAsString().contains("database secret"));
  }
  @Test void skipsCorsPreflightAndAuthenticationRoutes()throws Exception{
    JdbcTemplate db=mock(JdbcTemplate.class);AuthRateLimitFilter resolver=new AuthRateLimitFilter(db,new ObjectMapper(),20,"");
    filter(db,resolver).doFilter(new MockHttpServletRequest("OPTIONS","/api/v1/weddings"),new MockHttpServletResponse(),(q,s)->{});
    filter(db,resolver).doFilter(new MockHttpServletRequest("POST","/api/v1/auth/login"),new MockHttpServletResponse(),(q,s)->{});
    verifyNoInteractions(db);
  }
}
