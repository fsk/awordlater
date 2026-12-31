package life.awordlater.device.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.device.model.DevicePlatform;
import org.junit.jupiter.api.Test;

class DeviceEntityTest {

  private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");

  @Test
  void lastSeenUpdatesAreBoundedAndRevokedDevicesStayRevoked() {
    DeviceEntity device = registered("Phone");

    assertThat(device.active()).isTrue();
    assertThat(device.credentialMatches("a".repeat(64))).isTrue();
    assertThat(device.credentialMatches("b".repeat(64))).isFalse();
    assertThat(device.touch(NOW.plusSeconds(60))).isFalse();
    assertThat(device.touch(NOW.plusSeconds(15 * 60))).isTrue();
    device.rename("  Tablet  ");
    device.changeNotificationsEnabled(false);
    assertThat(device.getDisplayName()).isEqualTo("Tablet");
    assertThat(device.isNotificationsEnabled()).isFalse();

    device.revoke(NOW.plusSeconds(16 * 60));
    device.revoke(NOW.plusSeconds(17 * 60));
    assertThat(device.touch(NOW.plusSeconds(40 * 60))).isFalse();
    assertThat(device.active()).isFalse();
    assertThatThrownBy(() -> device.rename("Other")).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> device.changeNotificationsEnabled(true))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void rejectsBlankAndOversizedDisplayNames() {
    assertThatThrownBy(() -> registered(" ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> registered("x".repeat(81)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(DeviceEntity.requireDisplayName(" Phone ")).isEqualTo("Phone");
  }

  private static DeviceEntity registered(String displayName) {
    return DeviceEntity.register(
        UUID.randomUUID(), UUID.randomUUID(), "a".repeat(64), displayName, DevicePlatform.IOS, NOW);
  }
}
