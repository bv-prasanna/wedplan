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
import java.lang.reflect.Constructor;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
class BearerFilterTest {
  @AfterEach void clearContext(){SecurityContextHolder.clearContext();}
  private Object session(UUID tokenId,UUID user,String role,String kind,boolean mfa,Instant mfaAt,Instant last)throws Exception{
    Class<?> type=Class.forName("com.wedflow.security.SecurityConfig$SessionInfo");
    Constructor<?> c=type.getDeclaredConstructor(UUID.class,UUID.class,UUID.class,String.class,String.class,boolean.class,Instant.class,Instant.class);
    c.setAccessible(true);return c.newInstance(tokenId,user,UUID.randomUUID(),role,kind,mfa,mfaAt,last);
  }
  @Test void loadsCurrentRoleFromDatabaseAndClearsThreadContextAfterRequest()throws Exception{
    JdbcTemplate db=mock(JdbcTemplate.class);UUID user=UUID.randomUUID(),tokenId=UUID.randomUUID();String token="a".repeat(64);
    Object row=session(tokenId,user,"ADMIN","ACCESS",true,Instant.now(),Instant.now());
    doReturn(List.of(row)).when(db).query(anyString(),any(RowMapper.class),eq(SecurityConfig.sha256(token)));
    var request=new MockHttpServletRequest("GET","/api/v1/admin/summary");request.addHeader("Authorization","Bearer "+token);
    FilterChain chain=(req,res)->{
      var auth=SecurityContextHolder.getContext().getAuthentication();assertNotNull(auth);assertEquals(user,auth.getPrincipal());
      assertTrue(auth.getAuthorities().contains(new SimpleGrantedAuthority("ROLE_ADMIN")));assertEquals(tokenId,SecurityConfig.currentTokenId());
    };
    new SecurityConfig.BearerFilter(db).doFilter(request,new MockHttpServletResponse(),chain);
    assertNull(SecurityContextHolder.getContext().getAuthentication());
    verify(db).query(contains("JOIN app_users"),any(RowMapper.class),eq(SecurityConfig.sha256(token)));
  }
  @Test void revokedOrIdleTokenDoesNotAuthenticate()throws Exception{
    JdbcTemplate db=mock(JdbcTemplate.class);String token="b".repeat(64);
    doReturn(List.of()).when(db).query(anyString(),any(RowMapper.class),eq(SecurityConfig.sha256(token)));
    var request=new MockHttpServletRequest("GET","/api/v1/account/me");request.addHeader("Authorization","Bearer "+token);
    new SecurityConfig.BearerFilter(db).doFilter(request,new MockHttpServletResponse(),(req,res)->assertNull(SecurityContextHolder.getContext().getAuthentication()));
  }
  @Test void setupTokenCannotReachOtherRoutes()throws Exception{
    JdbcTemplate db=mock(JdbcTemplate.class);UUID user=UUID.randomUUID(),id=UUID.randomUUID();String token="d".repeat(64);
    Object row=session(id,user,"ADMIN","MFA_SETUP",false,null,Instant.now());
    doReturn(List.of(row)).when(db).query(anyString(),any(RowMapper.class),eq(SecurityConfig.sha256(token)));
    var request=new MockHttpServletRequest("GET","/api/v1/admin/summary");request.addHeader("Authorization","Bearer "+token);
    var response=new MockHttpServletResponse();
    new SecurityConfig.BearerFilter(db).doFilter(request,response,(req,res)->fail("restricted token must stop"));
    assertEquals(403,response.getStatus());assertTrue(response.getContentAsString().contains("MFA_FLOW_REQUIRED"));
  }
  @Test void tokenStoreOutageFailsClosedWith503()throws Exception{
    JdbcTemplate db=mock(JdbcTemplate.class);String token="c".repeat(64);
    doThrow(new DataAccessResourceFailureException("database secret")).when(db).query(anyString(),any(RowMapper.class),eq(SecurityConfig.sha256(token)));
    var request=new MockHttpServletRequest("GET","/api/v1/account/me");request.addHeader("Authorization","Bearer "+token);request.setAttribute("requestId","bearer-503");
    var response=new MockHttpServletResponse();
    new SecurityConfig.BearerFilter(db).doFilter(request,response,(req,res)->fail("chain must stop"));
    assertEquals(503,response.getStatus());assertTrue(response.getContentAsString().contains("SERVICE_UNAVAILABLE"));
    assertFalse(response.getContentAsString().contains("database secret"));assertNull(SecurityContextHolder.getContext().getAuthentication());
  }
  @Test void malformedTokenNeverQueriesDatabase()throws Exception{
    JdbcTemplate db=mock(JdbcTemplate.class);var request=new MockHttpServletRequest("GET","/api/v1/account/me");
    request.addHeader("Authorization","Bearer malformed");
    new SecurityConfig.BearerFilter(db).doFilter(request,new MockHttpServletResponse(),(req,res)->assertNull(SecurityContextHolder.getContext().getAuthentication()));
    verifyNoInteractions(db);
  }
}
