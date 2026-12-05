package com.wedflow.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Bounds API request bodies, including chunked requests without Content-Length. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestBodyLimitFilter extends OncePerRequestFilter {
  public static final String TOO_LARGE_ATTRIBUTE = "wedflow.requestBodyTooLarge";
  public static final long MAX_BODY_BYTES = 1_048_576L;
  private final ObjectMapper mapper;

  public RequestBodyLimitFilter(ObjectMapper mapper) {
    this.mapper = mapper;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !request.getRequestURI().startsWith("/api/");
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
      FilterChain chain) throws ServletException, IOException {
    if (request.getContentLengthLong() > MAX_BODY_BYTES) {
      writeTooLarge(response, String.valueOf(request.getAttribute("requestId")));
      return;
    }
    try {
      chain.doFilter(new LimitedRequest(request), response);
    } catch (PayloadTooLargeException ex) {
      request.setAttribute(TOO_LARGE_ATTRIBUTE, Boolean.TRUE);
      writeTooLarge(response, String.valueOf(request.getAttribute("requestId")));
    }
  }

  private void writeTooLarge(HttpServletResponse response, String requestId) throws IOException {
    response.setStatus(HttpStatus.PAYLOAD_TOO_LARGE.value());
    response.setContentType("application/problem+json");
    response.setHeader("Cache-Control", "no-store");
    response.setHeader("Pragma", "no-cache");
    mapper.writeValue(response.getWriter(), Map.of(
        "title", "Payload Too Large", "status", 413, "code", "PAYLOAD_TOO_LARGE",
        "detail", "Request body exceeds the 1 MiB limit.", "requestId", requestId));
  }

  private static final class PayloadTooLargeException extends IOException {
    PayloadTooLargeException() { super("Request body exceeds the configured limit"); }
  }

  private static final class LimitedRequest extends HttpServletRequestWrapper {
    private final HttpServletRequest original;
    private ServletInputStream limited;
    private BufferedReader reader;

    LimitedRequest(HttpServletRequest request) {
      super(request);
      this.original = request;
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
      if (limited == null) {
        ServletInputStream delegate = original.getInputStream();
        limited = new ServletInputStream() {
          private long bytesRead;
          private void count(long amount) throws IOException {
            if (amount <= 0) return;
            bytesRead += amount;
            if (bytesRead > MAX_BODY_BYTES) {
              original.setAttribute(TOO_LARGE_ATTRIBUTE, Boolean.TRUE);
              throw new PayloadTooLargeException();
            }
          }
          @Override public int read() throws IOException {
            int value = delegate.read();
            if (value != -1) count(1);
            return value;
          }
          @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            int amount = delegate.read(buffer, offset, length);
            count(amount);
            return amount;
          }
          @Override public boolean isFinished() { return delegate.isFinished(); }
          @Override public boolean isReady() { return delegate.isReady(); }
          @Override public void setReadListener(ReadListener listener) {
            delegate.setReadListener(listener);
          }
          @Override public void close() throws IOException { delegate.close(); }
        };
      }
      return limited;
    }

    @Override
    public BufferedReader getReader() throws IOException {
      if (reader == null) {
        String encoding = getCharacterEncoding();
        Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
        reader = new BufferedReader(new InputStreamReader(getInputStream(), charset));
      }
      return reader;
    }
  }
}
