package com.wedflow.security;
import org.junit.jupiter.api.Test;
import org.springframework.web.cors.CorsConfiguration;
import static org.junit.jupiter.api.Assertions.*;
class SecurityCorsTest {
 private final SecurityConfig config=new SecurityConfig();
 @Test void emptyOriginListDoesNotAllowBrowsers(){CorsConfiguration cors=config.corsConfigurationSource("").getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest("GET","/api/v1/weddings"));assertNotNull(cors);assertNull(cors.checkOrigin("https://attacker.example"));}
 @Test void configuredOriginAllowed(){CorsConfiguration cors=config.corsConfigurationSource("https://wedflow.example").getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest("GET","/api/v1/weddings"));assertEquals("https://wedflow.example",cors.checkOrigin("https://wedflow.example"));
   assertFalse(Boolean.TRUE.equals(cors.getAllowCredentials()));}
 @Test void unconfiguredOriginDenied(){CorsConfiguration cors=config.corsConfigurationSource("https://wedflow.example").getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest("GET","/api/v1/weddings"));assertNull(cors.checkOrigin("https://attacker.example"));}
 @Test void preflightMethodsRestricted(){CorsConfiguration cors=config.corsConfigurationSource("https://wedflow.example").getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest("OPTIONS","/api/v1/weddings"));assertNull(cors.checkHttpMethod(org.springframework.http.HttpMethod.TRACE));}
 @Test void crossOriginClientsCanReadSafeSupportReference(){
   CorsConfiguration cors=config.corsConfigurationSource("https://wedflow.example")
      .getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest("GET","/api/v1/weddings"));
   assertTrue(cors.getExposedHeaders().contains("X-Request-ID"));
   assertTrue(cors.getExposedHeaders().contains("X-Correlation-ID"));
   assertTrue(cors.getExposedHeaders().contains("Retry-After"));
 }
 @Test void wildcardOriginIsRejected(){assertThrows(IllegalStateException.class,()->config.corsConfigurationSource("*"));}
 @Test void insecureRemoteOriginIsRejected(){assertThrows(IllegalStateException.class,()->config.corsConfigurationSource("http://wedflow.example"));}
 @Test void localhostHttpIsAllowedOnlyForDevelopment(){
   CorsConfiguration cors=config.corsConfigurationSource("http://localhost:4173")
     .getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest("GET","/api/v1/weddings"));
   assertEquals("http://localhost:4173",cors.checkOrigin("http://localhost:4173"));
 }
}

