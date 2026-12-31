package life.awordlater.device.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record DeviceReplaceRequest(@NotBlank String selectionToken, @NotNull UUID deviceId) {}
