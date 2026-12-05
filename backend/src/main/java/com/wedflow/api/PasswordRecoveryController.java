package com.wedflow.api;

import com.wedflow.security.PasswordRecoveryService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth/password-reset")
public class PasswordRecoveryController {
  private final PasswordRecoveryService recovery;

  public PasswordRecoveryController(PasswordRecoveryService recovery) {
    this.recovery = recovery;
  }

  public record ResetRequest(@NotBlank @Email @Size(max = 254) String email) {}
  public record ResetConfirmation(
      @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String token,
      @NotBlank @Size(min = 12, max = 128) String newPassword) {}

  @PostMapping("/request")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public Map<String, String> request(@Valid @RequestBody ResetRequest input,
      HttpServletRequest request) {
    recovery.requestReset(input.email(), String.valueOf(request.getAttribute("requestId")));
    return Map.of("message", "If the account exists, a password reset code will be sent to its email address.");
  }

  @PostMapping("/confirm")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void confirm(@Valid @RequestBody ResetConfirmation input) {
    recovery.reset(input.token(), input.newPassword());
  }
}
