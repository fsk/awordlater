package life.awordlater.subscription.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class UsageLimitTest {

  @Test
  void finiteZeroAndPositiveLimitsRejectOverflowSafeExcess() {
    UsageLimit zero = UsageLimit.limited(0);
    UsageLimit ten = UsageLimit.limited(10);

    assertThat(zero.allows(0, 0)).isTrue();
    assertThat(zero.allows(0, 1)).isFalse();
    assertThat(ten.allows(10, 0)).isTrue();
    assertThat(ten.allows(9, 1)).isTrue();
    assertThat(ten.allows(10, 1)).isFalse();
    assertThat(ten.allows(11, 0)).isFalse();
    assertThat(ten.isUnlimited()).isFalse();
    assertThat(ten.remaining(3)).hasValue(7);
    assertThat(ten.remaining(10)).hasValue(0);
    assertThat(ten.remaining(12)).hasValue(0);
    assertThat(ten.allows(Long.MAX_VALUE, 1)).isFalse();
  }

  @Test
  void unlimitedNeverConsumesAFiniteRemainder() {
    UsageLimit unlimited = UsageLimit.unlimited();
    assertThat(unlimited.isUnlimited()).isTrue();
    assertThat(unlimited.allows(Long.MAX_VALUE, Long.MAX_VALUE)).isTrue();
    assertThat(unlimited.remaining(5)).isEmpty();
  }

  @Test
  void rejectsNegativeLimitsAndUsage() {
    assertThatThrownBy(() -> UsageLimit.limited(-1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> UsageLimit.limited(1).allows(-1, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> UsageLimit.limited(1).allows(0, -1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> UsageLimit.limited(1).remaining(-1))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
