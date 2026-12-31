package life.awordlater.device.dto.request;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record DeviceRetainRequest(@NotNull UUID deviceId) {}
