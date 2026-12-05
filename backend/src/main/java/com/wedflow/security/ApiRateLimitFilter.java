package com.wedflow.security;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.Map;
public class ApiRateLimitFilter extends OncePerRequestFilter {
  private static final Logger LOG=LoggerFactory.getLogger(ApiRateLimitFilter.class);
  private static final String UPSERT="""
      INSERT INTO api_client_rate_limits(route_key,method_group,client_hash,window_started_at,request_count,blocked_until)
      VALUES(?,?,?,CURRENT_TIMESTAMP,1,NULL)
      ON CONFLICT(route_key,method_group,client_hash) DO UPDATE SET
        request_count=CASE WHEN api_client_rate_limits.window_started_at<CURRENT_TIMESTAMP-INTERVAL '1 minute' THEN 1 ELSE api_client_rate_limits.request_count+1 END,
        window_started_at=CASE WHEN api_client_rate_limits.window_started_at<CURRENT_TIMESTAMP-INTERVAL '1 minute' THEN CURRENT_TIMESTAMP ELSE api_client_rate_limits.window_started_at END,
        blocked_until=CASE
          WHEN api_client_rate_limits.blocked_until>CURRENT_TIMESTAMP THEN api_client_rate_limits.blocked_until
          WHEN api_client_rate_limits.window_started_at<CURRENT_TIMESTAMP-INTERVAL '1 minute' THEN NULL
          WHEN api_client_rate_limits.request_count+1>? THEN CURRENT_TIMESTAMP+INTERVAL '1 minute'
          ELSE api_client_rate_limits.blocked_until END
      RETURNING (blocked_until IS NOT NULL AND blocked_until>CURRENT_TIMESTAMP)
      """;
  private final JdbcTemplate db;private final ObjectMapper mapper;private final AuthRateLimitFilter resolver;private final int readLimit,writeLimit;
  public ApiRateLimitFilter(JdbcTemplate db,ObjectMapper mapper,AuthRateLimitFilter resolver,int readLimit,int writeLimit){
    if(readLimit<10||readLimit>10000||writeLimit<10||writeLimit>5000)throw new IllegalStateException("API rate-limit values are outside the supported range");
    this.db=db;this.mapper=mapper;this.resolver=resolver;this.readLimit=readLimit;this.writeLimit=writeLimit;
  }
  @Override protected boolean shouldNotFilter(HttpServletRequest req){
    String path=req.getRequestURI();
    return !path.startsWith("/api/v1/")||"OPTIONS".equalsIgnoreCase(req.getMethod())||path.startsWith("/api/v1/auth/")||"/api/v1/razorpay/webhook".equals(path);
  }
  @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)throws ServletException,IOException{
    String[] segments=req.getRequestURI().split("/");
    String route=segments.length>3?"/api/v1/"+segments[3]:"/api/v1";
    String group="GET".equalsIgnoreCase(req.getMethod())?"READ":"WRITE";
    int limit="READ".equals(group)?readLimit:writeLimit;
    String requestId=String.valueOf(req.getAttribute("requestId"));
    String clientHash=SecurityConfig.sha256(resolver.clientAddress(req));
    try{
      Boolean blocked=db.queryForObject(UPSERT,Boolean.class,route,group,clientHash,limit);
      if(Boolean.TRUE.equals(blocked)){
        LOG.warn("security_event=api_rate_limited requestId={} route={} methodGroup={}",requestId,route,group);
        writeProblem(res,requestId,429,"RATE_LIMITED","This service is receiving too many requests. Please try again shortly.","60");return;
      }
    }catch(DataAccessException ex){
      LOG.error("security_event=api_rate_limit_unavailable requestId={} failureType={}",requestId,ex.getClass().getSimpleName());
      writeProblem(res,requestId,503,"SERVICE_UNAVAILABLE","The service is temporarily unavailable. Please try again later.",null);return;
    }
    chain.doFilter(req,res);
  }
  private void writeProblem(HttpServletResponse res,String requestId,int status,String code,String detail,String retryAfter)throws IOException{
    res.setStatus(status);res.setContentType("application/problem+json");res.setHeader("Cache-Control","no-store");res.setHeader("Pragma","no-cache");
    if(retryAfter!=null)res.setHeader("Retry-After",retryAfter);
    mapper.writeValue(res.getWriter(),Map.of("title",status==429?"Too Many Requests":"Service Unavailable","status",status,"code",code,"detail",detail,"requestId",requestId));
  }
  @Scheduled(fixedDelayString="${WEDFLOW_API_LIMIT_CLEANUP_MS:3600000}")
  public void cleanup(){db.update("DELETE FROM api_client_rate_limits WHERE window_started_at<CURRENT_TIMESTAMP-INTERVAL '1 day'");}
}
