package com.wedflow.api;
import com.wedflow.security.EmailVerificationService;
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
@RequestMapping("/api/v1/auth/email-verification")
public class EmailVerificationController {
  private final EmailVerificationService verification;
  public EmailVerificationController(EmailVerificationService verification){this.verification=verification;}
  public record Request(@NotBlank @Email @Size(max=254) String email) {}
  public record Confirmation(@NotBlank @Pattern(regexp="[0-9a-f]{64}") String token) {}
  @PostMapping("/request") @ResponseStatus(HttpStatus.ACCEPTED)
  public Map<String,String> request(@Valid @RequestBody Request input,HttpServletRequest request) {
    verification.requestForEmail(input.email(),String.valueOf(request.getAttribute("requestId")));
    return Map.of("message","If the account exists and needs verification, instructions will be sent to its email address.");
  }
  @PostMapping("/confirm") @ResponseStatus(HttpStatus.NO_CONTENT)
  public void confirm(@Valid @RequestBody Confirmation input){verification.verify(input.token());}
}
