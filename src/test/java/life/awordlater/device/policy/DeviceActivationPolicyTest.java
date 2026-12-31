package life.awordlater.device.policy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DeviceActivationPolicyTest {

  @Test
  void distinguishesActiveReuseInactiveReactivationAndCapacity() {
    assertThat(DeviceActivationPolicy.mayReuseActiveSlot(true, true)).isTrue();
    assertThat(DeviceActivationPolicy.mayReuseActiveSlot(true, false)).isFalse();
    assertThat(DeviceActivationPolicy.mayReactivateInactive(true, false, true)).isTrue();
    assertThat(DeviceActivationPolicy.mayReactivateInactive(true, false, false)).isFalse();
    assertThat(DeviceActivationPolicy.mayReactivateInactive(true, true, true)).isFalse();
    assertThat(DeviceActivationPolicy.requiresSelection(false, false)).isTrue();
    assertThat(DeviceActivationPolicy.requiresSelection(true, false)).isFalse();
    assertThat(DeviceActivationPolicy.requiresSelection(false, true)).isFalse();
  }
}
