package life.awordlater.device.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Locale;
import java.util.UUID;
import life.awordlater.device.model.DevicePlatform;

public record DeviceLoginRequest(
    @NotBlank @Email @Size(max = 254) String email,
    @NotBlank @Size(min = 8, max = 72) String password,
    @NotNull UUID installationId,
    String deviceCredential,
    @NotBlank @Size(max = 80) String displayName,
    @NotNull DevicePlatform platform) {

  public String normalizedEmail() {
    return email.toLowerCase(Locale.ROOT);
  }
}
