package com.wedflow.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * PostgreSQL-backed authentication endpoint throttling.
 *
 * POST login, registration, recovery, email-verification, MFA and administrator MFA-enrollment routes are limited. The remote address is used unless
 * the immediate peer is explicitly trusted; X-Forwarded-For is never trusted
 * merely because a client supplied it. Only a SHA-256 digest is persisted.
 */
public class AuthRateLimitFilter extends OncePerRequestFilter {
  private static final Logger LOG = LoggerFactory.getLogger(AuthRateLimitFilter.class);
  private static final String UPSERT = """
      INSERT INTO auth_client_rate_limits
        (route_key,client_hash,window_started_at,request_count,blocked_until)
      VALUES (?, ?, CURRENT_TIMESTAMP, 1, NULL)
      ON CONFLICT (route_key,client_hash) DO UPDATE SET
        request_count=CASE
          WHEN auth_client_rate_limits.window_started_at < CURRENT_TIMESTAMP - INTERVAL '1 minute'
          THEN 1 ELSE auth_client_rate_limits.request_count+1 END,
        window_started_at=CASE
          WHEN auth_client_rate_limits.window_started_at < CURRENT_TIMESTAMP - INTERVAL '1 minute'
          THEN CURRENT_TIMESTAMP ELSE auth_client_rate_limits.window_started_at END,
        blocked_until=CASE
          WHEN auth_client_rate_limits.blocked_until > CURRENT_TIMESTAMP
          THEN auth_client_rate_limits.blocked_until
          WHEN auth_client_rate_limits.window_started_at < CURRENT_TIMESTAMP - INTERVAL '1 minute'
          THEN NULL
          WHEN auth_client_rate_limits.request_count+1 > ?
          THEN CURRENT_TIMESTAMP + INTERVAL '1 minute'
          ELSE auth_client_rate_limits.blocked_until END
      RETURNING (blocked_until IS NOT NULL AND blocked_until > CURRENT_TIMESTAMP)
      """;

  private final JdbcTemplate db;
  private final ObjectMapper mapper;
  private static final int MFA_LIMIT_PER_MINUTE=5;
  private final int limitPerMinute;
  private final Set<String> trustedProxies;

  public AuthRateLimitFilter(JdbcTemplate db, ObjectMapper mapper,
      @Value("${WEDFLOW_AUTH_RATE_LIMIT_PER_MINUTE:20}") int limitPerMinute,
      @Value("${WEDFLOW_AUTH_TRUSTED_PROXIES:}") String trustedProxies) {
    if (limitPerMinute < 5 || limitPerMinute > 1000) {
      throw new IllegalStateException("WEDFLOW_AUTH_RATE_LIMIT_PER_MINUTE must be between 5 and 1000");
    }
    this.db = db;
    this.mapper = mapper;
    this.limitPerMinute = limitPerMinute;
    this.trustedProxies = Arrays.stream(trustedProxies.split(","))
        .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
    if (this.trustedProxies.stream().anyMatch(proxy -> !ipLiteral(proxy))) {
      throw new IllegalStateException("WEDFLOW_AUTH_TRUSTED_PROXIES must contain exact IP literals, not hostnames or CIDR ranges");
    }
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    if (!"POST".equalsIgnoreCase(request.getMethod())) return true;
    String path = request.getRequestURI();
    return !("/api/v1/auth/login".equals(path)
        || "/api/v1/auth/register".equals(path)
        || "/api/v1/auth/password-reset/request".equals(path)
        || "/api/v1/auth/password-reset/confirm".equals(path)
        || "/api/v1/auth/email-verification/request".equals(path)
        || "/api/v1/auth/email-verification/confirm".equals(path)
        || "/api/v1/auth/mfa/verify".equals(path)
        || "/api/v1/auth/mfa/step-up".equals(path)
        || "/api/v1/auth/refresh".equals(path)
        || "/api/v1/account/mfa/enroll".equals(path)
        || "/api/v1/account/mfa/confirm".equals(path));
  }

  String clientAddress(HttpServletRequest request) {
    String remote = request.getRemoteAddr();
    if (remote == null || remote.isBlank()) return "unknown";
    if (!trustedProxies.contains(remote)) return remote;

    String forwarded = request.getHeader("X-Forwarded-For");
    if (forwarded == null || forwarded.isBlank() || forwarded.length() > 512) return remote;
    String[] hops = forwarded.split(",");
    if (hops.length > 10) return remote;
    for (int i = hops.length - 1; i >= 0; i--) {
      String hop = hops[i].trim();
      if (!ipLiteral(hop)) return remote;
      if (!trustedProxies.contains(hop)) return hop;
    }
    return remote;
  }

  private static boolean ipLiteral(String value) {
    if (value == null || value.isBlank() || value.length() > 45) return false;
    if (value.indexOf(':') >= 0) {
      try { return InetAddress.getByName(value) instanceof Inet6Address; }
      catch (Exception ignored) { return false; }
    }
    String[] parts = value.split("\\.", -1);
    if (parts.length != 4) return false;
    for (String part : parts) {
      if (part.isEmpty() || part.length() > 3 || !part.matches("[0-9]+")) return false;
      try { if (Integer.parseInt(part) > 255) return false; }
      catch (NumberFormatException ignored) { return false; }
    }
    return true;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
      FilterChain chain) throws ServletException, IOException {
    String route = request.getRequestURI();
    String requestId = String.valueOf(request.getAttribute("requestId"));
    String resolvedClientAddress=clientAddress(request);
    request.setAttribute("clientAddress",resolvedClientAddress);
    String addressHash = SecurityConfig.sha256(resolvedClientAddress);
    try {
      int effectiveLimit=route.contains("/mfa/")?Math.min(limitPerMinute,MFA_LIMIT_PER_MINUTE):limitPerMinute;
      Boolean blocked = db.queryForObject(UPSERT, Boolean.class, route, addressHash, effectiveLimit);
      if (Boolean.TRUE.equals(blocked)) {
        LOG.warn("security_event=auth_rate_limited requestId={} route={}", requestId, route);
        writeProblem(response, requestId, 429, "RATE_LIMITED",
            "Too many sign-in requests. Please try again later.", "60");
        return;
      }
    } catch (DataAccessException ex) {
      LOG.error("security_event=auth_rate_limit_unavailable requestId={} failureType={}",
          requestId, ex.getClass().getSimpleName());
      writeProblem(response, requestId, 503, "SERVICE_UNAVAILABLE",
          "Sign-in is temporarily unavailable. Please try again later.", null);
      return;
    }
    chain.doFilter(request, response);
  }

  private void writeProblem(HttpServletResponse response, String requestId, int status,
      String code, String detail, String retryAfter) throws IOException {
    response.setStatus(status);
    response.setContentType("application/problem+json");
    response.setHeader("Cache-Control", "no-store");
    response.setHeader("Pragma", "no-cache");
    if (retryAfter != null) response.setHeader("Retry-After", retryAfter);
    mapper.writeValue(response.getWriter(), Map.of(
        "title", status == 429 ? "Too Many Requests" : "Service Unavailable",
        "status", status, "code", code, "detail", detail, "requestId", requestId));
  }

  @Scheduled(fixedDelayString = "${WEDFLOW_AUTH_LIMIT_CLEANUP_MS:3600000}")
  public void cleanupExpiredWindows() {
    db.update("DELETE FROM auth_client_rate_limits WHERE window_started_at < CURRENT_TIMESTAMP - INTERVAL '1 day'");
  }
}
