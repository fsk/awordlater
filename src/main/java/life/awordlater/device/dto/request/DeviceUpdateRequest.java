package life.awordlater.device.dto.request;

import jakarta.validation.constraints.Size;

public record DeviceUpdateRequest(
    @Size(max = 80) String displayName, Boolean notificationsEnabled) {}
