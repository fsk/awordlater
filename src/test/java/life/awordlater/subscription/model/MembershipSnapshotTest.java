package life.awordlater.subscription.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MembershipSnapshotTest {

  private static final Instant VALID_UNTIL = Instant.parse("2026-02-01T12:00:00Z");

  @Test
  void freeAndPremiumSnapshotsExposeImmutableFeatures() {
    MembershipSnapshot free = MembershipSnapshot.free(freeLimits());
    MembershipSnapshot monthly =
        MembershipSnapshot.premium(SubscriptionPlan.MONTHLY, premiumLimits(), VALID_UNTIL);
    MembershipSnapshot lifetime =
        MembershipSnapshot.premium(SubscriptionPlan.LIFETIME, premiumLimits(), null);

    assertThat(free.isPremium()).isFalse();
    assertThat(free.plan()).isNull();
    assertThat(free.validUntil()).isNull();
    assertThat(free.hasFeature(Feature.AI_WORD_COMPLETION)).isFalse();
    assertThat(monthly.isPremium()).isTrue();
    assertThat(monthly.hasFeature(Feature.CUSTOM_CHALLENGE_TARGET)).isTrue();
    assertThat(monthly.features()).containsExactlyInAnyOrder(Feature.values());
    assertThatThrownBy(() -> monthly.features().add(Feature.OFFLINE_SYNC))
        .isInstanceOf(UnsupportedOperationException.class);
    assertThat(lifetime.validUntil()).isNull();
    assertThat(lifetime.plan()).isEqualTo(SubscriptionPlan.LIFETIME);
  }

  @Test
  void rejectsInconsistentTierProductAndValidityCombinations() {
    assertThatThrownBy(
            () ->
                new MembershipSnapshot(
                    MembershipTier.FREE, SubscriptionPlan.MONTHLY, Set.of(), freeLimits(), null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new MembershipSnapshot(
                    MembershipTier.FREE,
                    null,
                    EnumSet.of(Feature.OFFLINE_STUDY),
                    freeLimits(),
                    null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MembershipSnapshot.premium(null, premiumLimits(), VALID_UNTIL))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                MembershipSnapshot.premium(SubscriptionPlan.LIFETIME, premiumLimits(), VALID_UNTIL))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> MembershipSnapshot.premium(SubscriptionPlan.YEARLY, premiumLimits(), null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static MembershipLimits freeLimits() {
    return new MembershipLimits(
        UsageLimit.limited(10),
        UsageLimit.limited(10),
        UsageLimit.limited(0),
        UsageLimit.limited(1),
        UsageLimit.limited(1),
        UsageLimit.limited(1),
        List.of(10),
        10);
  }

  private static MembershipLimits premiumLimits() {
    return new MembershipLimits(
        UsageLimit.unlimited(),
        UsageLimit.unlimited(),
        UsageLimit.limited(50),
        UsageLimit.limited(3),
        UsageLimit.unlimited(),
        UsageLimit.limited(3),
        List.of(5, 10, 15, 20, 30),
        10);
  }
}
