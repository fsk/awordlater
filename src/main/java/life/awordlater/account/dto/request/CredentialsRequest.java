package life.awordlater.account.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Locale;

public record CredentialsRequest(
    @NotBlank @Email @Size(max = 254) String email,
    @NotBlank @Size(min = 8, max = 72) String password,
    String zone) {
  public String normalizedEmail() {
    return email.toLowerCase(Locale.ROOT);
  }
}
