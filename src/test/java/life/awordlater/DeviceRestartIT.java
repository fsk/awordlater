package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import life.awordlater.device.dto.request.DeviceLoginRequest;
import life.awordlater.device.dto.request.DeviceRegisterRequest;
import life.awordlater.device.model.DevicePlatform;
import life.awordlater.device.service.DeviceService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class DeviceRestartIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void restartPreservesDeviceBindingAndCredentialProof() {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    UUID installationId = UUID.randomUUID();
    UUID deviceId;
    String credential;
    try (ConfigurableApplicationContext first = start()) {
      var registered =
          first
              .getBean(DeviceService.class)
              .register(
                  new DeviceRegisterRequest(
                      email, password, "UTC", installationId, "Phone", DevicePlatform.IOS));
      deviceId = registered.deviceId();
      credential = registered.deviceCredential();
      assertThat(deviceCount(first)).isEqualTo(1);
    }
    try (ConfigurableApplicationContext second = start()) {
      var login =
          second
              .getBean(DeviceService.class)
              .login(
                  new DeviceLoginRequest(
                      email, password, installationId, credential, "Phone", DevicePlatform.IOS));
      assertThat(login.limited()).isFalse();
      assertThat(login.session().deviceId()).isEqualTo(deviceId);
      assertThat(deviceCount(second)).isEqualTo(1);
      Integer sessions =
          second
              .getBean(JdbcTemplate.class)
              .queryForObject(
                  "select count(*) from sessions where device_id = ?", Integer.class, deviceId);
      assertThat(sessions).isEqualTo(2);
    }
  }

  private ConfigurableApplicationContext start() {
    return new SpringApplicationBuilder(
            AwordlaterApplication.class, MutableClockConfiguration.class)
        .run(
            "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
            "--spring.datasource.username=" + POSTGRES.getUsername(),
            "--spring.datasource.password=" + POSTGRES.getPassword(),
            "--spring.profiles.active=test",
            "--awordlater.payment.mock.enabled=true",
            "--awordlater.recycle.enabled=false",
            "--server.port=0");
  }

  private int deviceCount(ConfigurableApplicationContext context) {
    Integer count =
        context
            .getBean(JdbcTemplate.class)
            .queryForObject("select count(*) from devices where revoked_at is null", Integer.class);
    return count == null ? 0 : count;
  }
}
