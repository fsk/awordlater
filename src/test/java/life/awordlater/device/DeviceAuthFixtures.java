package life.awordlater.device;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public final class DeviceAuthFixtures {

  private DeviceAuthFixtures() {}

  public static Map<String, String> register(String email, String password) {
    return register(email, password, "UTC", UUID.randomUUID().toString());
  }

  public static Map<String, String> register(
      String email, String password, String zone, String installationId) {
    Map<String, String> body = new LinkedHashMap<>();
    body.put("email", email);
    body.put("password", password);
    body.put("zone", zone);
    body.put("installationId", installationId);
    body.put("displayName", "Test device");
    body.put("platform", "IOS");
    return body;
  }

  public static Map<String, String> login(
      String email, String password, String installationId, String credential) {
    Map<String, String> body = new LinkedHashMap<>();
    body.put("email", email);
    body.put("password", password);
    body.put("installationId", installationId);
    body.put("deviceCredential", credential);
    body.put("displayName", "Test device");
    body.put("platform", "IOS");
    return body;
  }
}
