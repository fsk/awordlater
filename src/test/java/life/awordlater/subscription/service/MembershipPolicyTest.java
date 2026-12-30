package life.awordlater.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import life.awordlater.subscription.config.MembershipProperties;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.Feature;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import org.junit.jupiter.api.Test;

class MembershipPolicyTest {

  private static final MembershipProperties PROPERTIES =
      new MembershipProperties(
          10, 10, 0, 50, 1, 3, 1, 1, 3, 10, List.of(10), List.of(5, 10, 15, 20, 30), 7, 30, 90);

  @Test
  void buildsApprovedFreeAndPremiumLimitsAndOfflineCaps() {
    MembershipPolicy policy = new MembershipPolicy(PROPERTIES);

    assertThat(policy.freeSnapshot().isPremium()).isFalse();
    assertThat(policy.freeSnapshot().limits().dailyWordAdditions().finiteValue()).isEqualTo(10);
    assertThat(policy.freeSnapshot().limits().dailyAiGenerations().finiteValue()).isZero();
    assertThat(policy.freeSnapshot().limits().allowedChallengeTargets()).containsExactly(10);

    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(
            java.util.UUID.fromString("11111111-1111-1111-1111-111111111111"),
            SubscriptionProvider.MOCK,
            "sub-m",
            java.time.Instant.parse("2026-01-01T12:00:00Z"),
            java.time.Instant.parse("2026-02-01T12:00:00Z"));
    var premium = policy.premiumSnapshot(monthly);
    assertThat(premium.isPremium()).isTrue();
    assertThat(premium.hasFeature(Feature.SPACED_REPETITION)).isTrue();
    assertThat(premium.limits().dailyWordAdditions().isUnlimited()).isTrue();
    assertThat(premium.limits().dailyAiGenerations().finiteValue()).isEqualTo(50);
    assertThat(premium.limits().languagePairs().isUnlimited()).isTrue();
    assertThat(premium.validUntil()).isEqualTo(monthly.getExpiresAt());

    monthly.enterGracePeriod(java.time.Instant.parse("2026-02-04T12:00:00Z"));
    assertThat(policy.premiumSnapshot(monthly).validUntil())
        .isEqualTo(java.time.Instant.parse("2026-02-04T12:00:00Z"));

    SubscriptionEntity lifetime =
        SubscriptionEntity.lifetime(
            java.util.UUID.fromString("11111111-1111-1111-1111-111111111111"),
            SubscriptionProvider.MOCK,
            "sub-l",
            java.time.Instant.parse("2026-01-01T12:00:00Z"));
    assertThat(policy.premiumSnapshot(lifetime).validUntil()).isNull();
    assertThat(policy.premiumSnapshot(lifetime).plan()).isEqualTo(SubscriptionPlan.LIFETIME);

    assertThat(policy.offlineAuthorizationCap(SubscriptionPlan.MONTHLY))
        .isEqualTo(Duration.ofDays(7));
    assertThat(policy.offlineAuthorizationCap(SubscriptionPlan.YEARLY))
        .isEqualTo(Duration.ofDays(30));
    assertThat(policy.offlineAuthorizationCap(SubscriptionPlan.LIFETIME))
        .isEqualTo(Duration.ofDays(90));
  }
}
