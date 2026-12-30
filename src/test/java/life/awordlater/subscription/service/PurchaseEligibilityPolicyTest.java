package life.awordlater.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import org.junit.jupiter.api.Test;

class PurchaseEligibilityPolicyTest {

  private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
  private static final Instant MONTH_END = Instant.parse("2026-02-01T00:00:00Z");

  @Test
  void freeAccountsMayPurchaseAnyPlan() {
    assertThat(PurchaseEligibilityPolicy.allows(null, SubscriptionPlan.MONTHLY, START)).isTrue();
    assertThat(PurchaseEligibilityPolicy.allows(null, SubscriptionPlan.YEARLY, START)).isTrue();
    assertThat(PurchaseEligibilityPolicy.allows(null, SubscriptionPlan.LIFETIME, START)).isTrue();
  }

  @Test
  void occupyingRecurringAllowsOnlyLifetimeUpgrade() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    assertThat(PurchaseEligibilityPolicy.allows(monthly, SubscriptionPlan.MONTHLY, START))
        .isFalse();
    assertThat(PurchaseEligibilityPolicy.allows(monthly, SubscriptionPlan.YEARLY, START)).isFalse();
    assertThat(PurchaseEligibilityPolicy.allows(monthly, SubscriptionPlan.LIFETIME, START))
        .isTrue();
  }

  @Test
  void occupyingLifetimeRejectsEveryPurchase() {
    SubscriptionEntity lifetime =
        SubscriptionEntity.lifetime(OWNER, SubscriptionProvider.MOCK, "sub-l", START);
    assertThat(PurchaseEligibilityPolicy.allows(lifetime, SubscriptionPlan.MONTHLY, START))
        .isFalse();
    assertThat(PurchaseEligibilityPolicy.allows(lifetime, SubscriptionPlan.YEARLY, START))
        .isFalse();
    assertThat(PurchaseEligibilityPolicy.allows(lifetime, SubscriptionPlan.LIFETIME, START))
        .isFalse();
  }

  @Test
  void expiredRecurringDoesNotBlockANewPurchase() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    assertThat(PurchaseEligibilityPolicy.allows(monthly, SubscriptionPlan.YEARLY, MONTH_END))
        .isTrue();
  }

  @Test
  void occupyingYearlyRejectsDirectMonthlyPurchase() {
    SubscriptionEntity yearly =
        SubscriptionEntity.yearly(
            OWNER,
            SubscriptionProvider.MOCK,
            "sub-y",
            START,
            Instant.parse("2027-01-01T00:00:00Z"));
    assertThat(PurchaseEligibilityPolicy.allows(yearly, SubscriptionPlan.MONTHLY, START)).isFalse();
    assertThat(PurchaseEligibilityPolicy.allows(yearly, SubscriptionPlan.YEARLY, START)).isFalse();
    assertThat(PurchaseEligibilityPolicy.allows(yearly, SubscriptionPlan.LIFETIME, START)).isTrue();
  }

  @Test
  void gracePeriodRecurringAllowsOnlyLifetimeUpgrade() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-g", START, MONTH_END);
    monthly.enterGracePeriod(Instant.parse("2026-02-04T00:00:00Z"));
    Instant duringGrace = Instant.parse("2026-02-02T00:00:00Z");
    assertThat(PurchaseEligibilityPolicy.allows(monthly, SubscriptionPlan.MONTHLY, duringGrace))
        .isFalse();
    assertThat(PurchaseEligibilityPolicy.allows(monthly, SubscriptionPlan.YEARLY, duringGrace))
        .isFalse();
    assertThat(PurchaseEligibilityPolicy.allows(monthly, SubscriptionPlan.LIFETIME, duringGrace))
        .isTrue();
  }

  @Test
  void futureStartOccupyingGrantIsNotTreatedAsExpired() {
    Instant futureStart = Instant.parse("2026-03-01T00:00:00Z");
    Instant futureEnd = Instant.parse("2026-04-01T00:00:00Z");
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(
            OWNER, SubscriptionProvider.MOCK, "sub-f", futureStart, futureEnd);
    assertThat(PurchaseEligibilityPolicy.allows(monthly, SubscriptionPlan.MONTHLY, START))
        .isFalse();
    assertThat(PurchaseEligibilityPolicy.allows(monthly, SubscriptionPlan.LIFETIME, START))
        .isTrue();
  }
}
