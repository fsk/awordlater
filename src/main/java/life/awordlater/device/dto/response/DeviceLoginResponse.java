package life.awordlater.device.dto.response;

import java.util.UUID;

public record DeviceLoginResponse(String token, UUID deviceId, String deviceCredential) {}
