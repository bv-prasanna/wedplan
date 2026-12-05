package com.wedflow.api;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RequestIdFilterTest {
  @Test
  void generatesUntrustedCallerIndependentRequestAndCorrelationIds() throws Exception {
    var request = new MockHttpServletRequest("GET", "/api/v1/account/me");
    request.addHeader("X-Request-ID", "attacker-request");
    request.addHeader("X-Correlation-ID", "attacker-correlation");
    var response = new MockHttpServletResponse();

    new RequestIdFilter().doFilter(request, response, new MockFilterChain());

    String requestId = response.getHeader("X-Request-ID");
    String correlationId = response.getHeader("X-Correlation-ID");
    assertNotNull(requestId);
    assertDoesNotThrow(() -> UUID.fromString(requestId));
    assertEquals(requestId, correlationId);
    assertNotEquals("attacker-request", requestId);
    assertNotEquals("attacker-correlation", correlationId);
    assertNull(MDC.get("requestId"));
  }
}
