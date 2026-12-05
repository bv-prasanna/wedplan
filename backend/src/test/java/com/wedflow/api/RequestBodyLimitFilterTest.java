package com.wedflow.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

class RequestBodyLimitFilterTest {
  @Test
  void rejectsDeclaredOversizedApiBodyBeforeControllerRuns() throws Exception {
    var request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
    request.setAttribute("requestId", "body-limit-1");
    request.setContent(new byte[(int) RequestBodyLimitFilter.MAX_BODY_BYTES + 1]);
    var response = new MockHttpServletResponse();
    final boolean[] reached = {false};

    new RequestBodyLimitFilter(new ObjectMapper()).doFilter(request, response,
        (req, res) -> reached[0] = true);

    assertEquals(413, response.getStatus());
    assertFalse(reached[0]);
    assertTrue(response.getContentAsString().contains("PAYLOAD_TOO_LARGE"));
    assertTrue(response.getContentAsString().contains("body-limit-1"));
  }

  @Test
  void countsChunkedBodiesWithoutContentLength() throws Exception {
    var request = new MockHttpServletRequest("POST", "/api/v1/razorpay/webhook") {
      @Override public long getContentLengthLong() { return -1; }
    };
    request.setAttribute("requestId", "body-limit-2");
    request.setContent(new byte[(int) RequestBodyLimitFilter.MAX_BODY_BYTES + 1]);
    var response = new MockHttpServletResponse();
    FilterChain consumeBody = (req, res) -> req.getInputStream().readAllBytes();

    new RequestBodyLimitFilter(new ObjectMapper()).doFilter(request, response, consumeBody);

    assertEquals(413, response.getStatus());
    assertTrue(Boolean.TRUE.equals(request.getAttribute(RequestBodyLimitFilter.TOO_LARGE_ATTRIBUTE)));
  }

  @Test
  void leavesNonApiStaticRequestsUntouched() throws Exception {
    var request = new MockHttpServletRequest("GET", "/styles.css");
    var response = new MockHttpServletResponse();
    final boolean[] reached = {false};

    new RequestBodyLimitFilter(new ObjectMapper()).doFilter(request, response,
        (req, res) -> reached[0] = true);

    assertTrue(reached[0]);
    assertEquals(200, response.getStatus());
  }
}
