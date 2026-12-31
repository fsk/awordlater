package life.awordlater.device.dto.response;

import java.util.List;

public record DeviceLimitResponse(
    String code, String selectionToken, List<DeviceResponse> devices) {}
