package com.wedflow.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.time.Instant;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
  private static final Logger LOG = LoggerFactory.getLogger(SecurityConfig.class);

  @Bean
  CorsConfigurationSource corsConfigurationSource(
      @Value("${WEDFLOW_ALLOWED_ORIGINS:}") String origins) {
    CorsConfiguration config = new CorsConfiguration();
    if (!origins.isBlank()) {
      List<String> allowedOrigins = Arrays.stream(origins.split(","))
          .map(String::trim).filter(v -> !v.isEmpty()).toList();
      for (String origin : allowedOrigins) {
        validateAllowedOrigin(origin);
      }
      config.setAllowedOrigins(allowedOrigins);
    }
    config.setAllowedMethods(List.of("GET", "POST", "PATCH", "PUT", "DELETE", "OPTIONS"));
    config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Geo-Latitude",
        "X-Geo-Longitude", "X-Geo-Accuracy-M"));
    config.setExposedHeaders(List.of("X-Request-ID", "X-Correlation-ID", "Retry-After"));
    config.setAllowCredentials(false);
    config.setMaxAge(3600L);
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/api/**", config);
    return source;
  }

  private static void validateAllowedOrigin(String origin) {
    if ("*".equals(origin)) {
      throw new IllegalStateException("WEDFLOW_ALLOWED_ORIGINS must not contain wildcard origins");
    }
    try {
      URI uri = URI.create(origin);
      String scheme = uri.getScheme();
      String host = uri.getHost();
      boolean localDevelopment = host != null &&
          (host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1"));
      boolean secureScheme = "https".equalsIgnoreCase(scheme);
      boolean localHttp = localDevelopment && "http".equalsIgnoreCase(scheme);
      if (host == null || (!secureScheme && !localHttp) ||
          uri.getRawUserInfo() != null ||
          (uri.getRawPath() != null && !uri.getRawPath().isEmpty()) ||
          uri.getRawQuery() != null || uri.getRawFragment() != null) {
        throw new IllegalStateException("Each CORS origin must be an exact HTTPS origin (HTTP localhost only for development)");
      }
    } catch (IllegalArgumentException ex) {
      throw new IllegalStateException("Invalid WEDFLOW_ALLOWED_ORIGINS entry", ex);
    }
  }

  @Bean
  PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder(12);
  }

  @Bean
  AuthRateLimitFilter authRateLimitFilter(JdbcTemplate db, ObjectMapper mapper,
      @Value("${WEDFLOW_AUTH_RATE_LIMIT_PER_MINUTE:20}") int limit,
      @Value("${WEDFLOW_AUTH_TRUSTED_PROXIES:}") String trustedProxies) {
    return new AuthRateLimitFilter(db, mapper, limit, trustedProxies);
  }

  // These filters are installed only inside Spring Security's ordered chain,
  // not also as duplicate servlet-container filters.
  @Bean
  FilterRegistrationBean<AuthRateLimitFilter> authRateLimitServletRegistration(
      AuthRateLimitFilter filter) {
    FilterRegistrationBean<AuthRateLimitFilter> registration = new FilterRegistrationBean<>(filter);
    registration.setEnabled(false);
    return registration;
  }

  @Bean
  ApiRateLimitFilter apiRateLimitFilter(JdbcTemplate db,ObjectMapper mapper,AuthRateLimitFilter addressResolver,
      @Value("${WEDFLOW_API_READ_RATE_LIMIT_PER_MINUTE:300}") int readLimit,
      @Value("${WEDFLOW_API_WRITE_RATE_LIMIT_PER_MINUTE:120}") int writeLimit) {
    return new ApiRateLimitFilter(db,mapper,addressResolver,readLimit,writeLimit);
  }

  @Bean
  FilterRegistrationBean<ApiRateLimitFilter> apiRateLimitServletRegistration(ApiRateLimitFilter filter) {
    FilterRegistrationBean<ApiRateLimitFilter> registration=new FilterRegistrationBean<>(filter);
    registration.setEnabled(false);
    return registration;
  }

  @Bean
  FilterRegistrationBean<BearerFilter> bearerServletRegistration(BearerFilter filter) {
    FilterRegistrationBean<BearerFilter> registration = new FilterRegistrationBean<>(filter);
    registration.setEnabled(false);
    return registration;
  }

  @Bean
  SecurityFilterChain security(HttpSecurity http,BearerFilter bearer,
      AuthRateLimitFilter rateLimit,ApiRateLimitFilter apiRateLimit,ObjectMapper mapper) throws Exception {
    return http
        // Stateless bearer tokens are sent in Authorization, never ambient cookies.
        .csrf(csrf -> csrf.disable())
        .cors(cors -> {})
        .headers(headers -> headers
            .contentTypeOptions(opts -> {})
            .frameOptions(frame -> frame.deny())
            .referrerPolicy(referrer -> referrer.policy(
                ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN)))
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(ex -> ex
            .authenticationEntryPoint((req, res, err) -> {
              String requestId = String.valueOf(req.getAttribute("requestId"));
              LOG.warn("security_event=authentication_required requestId={} method={} path={}",
                  requestId, req.getMethod(), req.getRequestURI());
              res.setStatus(HttpStatus.UNAUTHORIZED.value());
              res.setContentType("application/problem+json");
              res.setHeader("Cache-Control", "no-store");
              res.setHeader("Pragma", "no-cache");
              res.setHeader("WWW-Authenticate", "Bearer");
              mapper.writeValue(res.getWriter(), Map.of(
                  "title", "Unauthorized", "status", 401, "code", "UNAUTHORIZED",
                  "detail", "Authentication is required.", "requestId", requestId));
            })
            .accessDeniedHandler((req, res, err) -> {
              String requestId = String.valueOf(req.getAttribute("requestId"));
              LOG.warn("security_event=authorization_denied requestId={} method={} path={}",
                  requestId, req.getMethod(), req.getRequestURI());
              res.setStatus(HttpStatus.FORBIDDEN.value());
              res.setContentType("application/problem+json");
              res.setHeader("Cache-Control", "no-store");
              res.setHeader("Pragma", "no-cache");
              mapper.writeValue(res.getWriter(), Map.of(
                  "title", "Forbidden", "status", 403, "code", "FORBIDDEN",
                  "detail", "You do not have permission to perform this action.",
                  "requestId", requestId));
            }))
        .authorizeHttpRequests(a -> a
            .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                "/api/v1/auth/password-reset/request", "/api/v1/auth/password-reset/confirm",
                "/api/v1/auth/email-verification/request", "/api/v1/auth/email-verification/confirm", "/api/v1/auth/refresh",
                "/api/v1/razorpay/webhook").permitAll()
            .requestMatchers(HttpMethod.GET, "/api/v1/vendors", "/actuator/health/**").permitAll()
            .anyRequest().authenticated())
        .addFilterBefore(rateLimit, UsernamePasswordAuthenticationFilter.class)
        .addFilterAfter(apiRateLimit, AuthRateLimitFilter.class)
        .addFilterAfter(bearer, ApiRateLimitFilter.class)
        .httpBasic(b -> b.disable())
        .formLogin(f -> f.disable())
        .logout(l -> l.disable())
        .build();
  }

  public record SessionDetails(UUID tokenId,UUID familyId,boolean mfaVerified,Instant mfaVerifiedAt,String tokenKind) {}
  private record SessionInfo(UUID tokenId,UUID userId,UUID familyId,String role,String tokenKind,
      boolean mfaVerified,Instant mfaVerifiedAt,Instant lastUsedAt) {}

  public static SessionDetails currentSessionDetails() {
    var auth=SecurityContextHolder.getContext().getAuthentication();
    return auth!=null&&auth.getDetails() instanceof SessionDetails details?details:null;
  }

  public static UUID currentTokenId() {
    SessionDetails details=currentSessionDetails();
    if(details==null)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    return details.tokenId();
  }
  public static UUID currentFamilyId() {
    SessionDetails details=currentSessionDetails();
    if(details==null||details.familyId()==null)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    return details.familyId();
  }

  public static UUID currentUser() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null || !(auth.getPrincipal() instanceof UUID id)) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
    return id;
  }

  public static String sha256(String raw) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(raw.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  @Component
  public static class BearerFilter extends OncePerRequestFilter {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    @Autowired
    public BearerFilter(JdbcTemplate db, ObjectMapper mapper) {
      this.db = db;
      this.mapper = mapper;
    }

    // Convenience constructor for focused filter unit tests.
    public BearerFilter(JdbcTemplate db) {
      this(db, new ObjectMapper());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,
        FilterChain chain) throws IOException,ServletException {
      SecurityContextHolder.clearContext();
      try {
        String value=req.getHeader("Authorization");
        if(value!=null&&value.startsWith("Bearer ")) {
          String token=value.substring(7);
          if(token.matches("[0-9a-f]{64}")) {
            try {
              List<SessionInfo> users=db.query("""
                  SELECT t.id,t.user_id,t.family_id,u.role,t.token_kind,t.mfa_verified,t.mfa_verified_at,t.last_used_at
                  FROM auth_tokens t JOIN app_users u ON u.id=t.user_id
                  WHERE t.token_hash=? AND t.revoked_at IS NULL AND t.expires_at>CURRENT_TIMESTAMP
                    AND t.last_used_at>CURRENT_TIMESTAMP-INTERVAL '30 minutes'
                  """,(rs,n)->new SessionInfo(rs.getObject("id",UUID.class),
                      rs.getObject("user_id",UUID.class),rs.getObject("family_id",UUID.class),rs.getString("role"),rs.getString("token_kind"),
                      rs.getBoolean("mfa_verified"),
                      rs.getTimestamp("mfa_verified_at")==null?null:rs.getTimestamp("mfa_verified_at").toInstant(),
                      rs.getTimestamp("last_used_at").toInstant()),sha256(token));
              if(!users.isEmpty()) {
                SessionInfo user=users.get(0);
                String path=req.getRequestURI();
                boolean admin="ADMIN".equals(user.role())||"SUPER_ADMIN".equals(user.role());
                boolean allowed=true;
                String authority=null;
                if("MFA_SETUP".equals(user.tokenKind())) {
                  allowed="POST".equalsIgnoreCase(req.getMethod()) &&
                      ("/api/v1/account/mfa/enroll".equals(path)||"/api/v1/account/mfa/confirm".equals(path));
                  authority="ROLE_MFA_SETUP";
                } else if("MFA_CHALLENGE".equals(user.tokenKind())) {
                  allowed="POST".equalsIgnoreCase(req.getMethod())&&"/api/v1/auth/mfa/verify".equals(path);
                  authority="ROLE_MFA_CHALLENGE";
                } else if("ACCESS".equals(user.tokenKind())) {
                  allowed=!admin||user.mfaVerified();
                  authority="ROLE_"+user.role();
                } else {
                  allowed=false;
                }
                if(!allowed) {
                  res.setStatus(HttpStatus.FORBIDDEN.value());
                  res.setContentType("application/problem+json");
                  res.setHeader("Cache-Control","no-store");
                  res.setHeader("Pragma","no-cache");
                  mapper.writeValue(res.getWriter(),Map.of(
                      "title","Forbidden","status",403,"code","MFA_FLOW_REQUIRED",
                      "detail","Complete the required administrator authentication step.",
                      "requestId",String.valueOf(req.getAttribute("requestId"))));
                  return;
                }
                if(user.lastUsedAt().isBefore(Instant.now().minusSeconds(300))) {
                  db.update("UPDATE auth_tokens SET last_used_at=CURRENT_TIMESTAMP WHERE id=? AND last_used_at<CURRENT_TIMESTAMP-INTERVAL '5 minutes'",
                      user.tokenId());
                }
                var authentication=new UsernamePasswordAuthenticationToken(user.userId(),null,
                    List.of(new SimpleGrantedAuthority(authority)));
                authentication.setDetails(new SessionDetails(user.tokenId(),user.familyId(),user.mfaVerified(),
                    user.mfaVerifiedAt(),user.tokenKind()));
                SecurityContextHolder.getContext().setAuthentication(authentication);
              } else {
                LOG.warn("security_event=invalid_or_idle_bearer requestId={} method={} path={}",
                    req.getAttribute("requestId"),req.getMethod(),req.getRequestURI());
              }
            } catch(DataAccessException ex) {
              LOG.error("security_event=bearer_store_unavailable requestId={} failureType={}",
                  req.getAttribute("requestId"),ex.getClass().getSimpleName());
              res.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
              res.setContentType("application/problem+json");
              res.setHeader("Cache-Control","no-store");
              res.setHeader("Pragma","no-cache");
              mapper.writeValue(res.getWriter(),Map.of(
                  "title","Service Unavailable","status",503,"code","SERVICE_UNAVAILABLE",
                  "detail","Authentication is temporarily unavailable. Please try again later.",
                  "requestId",String.valueOf(req.getAttribute("requestId"))));
              return;
            }
          } else {
            LOG.warn("security_event=malformed_bearer requestId={} method={} path={}",
                req.getAttribute("requestId"),req.getMethod(),req.getRequestURI());
          }
        }
        chain.doFilter(req,res);
      } finally {
        SecurityContextHolder.clearContext();
      }
    }
  }
}
