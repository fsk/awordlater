package life.awordlater.device.dto.response;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.device.model.DevicePlatform;

public record DeviceResponse(
    UUID id,
    String displayName,
    DevicePlatform platform,
    boolean current,
    Instant registeredAt,
    Instant lastSeenAt,
    boolean notificationsEnabled) {}
