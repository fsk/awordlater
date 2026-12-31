package life.awordlater.device.service;

import life.awordlater.device.dto.response.DeviceLimitResponse;
import life.awordlater.device.dto.response.DeviceLoginResponse;

public record DeviceLoginResult(DeviceLoginResponse session, DeviceLimitResponse limit) {

  public static DeviceLoginResult issued(DeviceLoginResponse session) {
    return new DeviceLoginResult(session, null);
  }

  public static DeviceLoginResult limited(DeviceLimitResponse limit) {
    return new DeviceLoginResult(null, limit);
  }

  public boolean limited() {
    return limit != null;
  }
}
