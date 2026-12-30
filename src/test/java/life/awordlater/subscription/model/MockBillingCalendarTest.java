package life.awordlater.subscription.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class MockBillingCalendarTest {

  @Test
  void monthlyAndYearlyUseCalendarAnniversariesInUtc() {
    Instant januaryThirtyFirst = Instant.parse("2027-01-31T12:00:00Z");
    Instant februaryEnd =
        MockBillingCalendar.firstPeriodEnd(SubscriptionPlan.MONTHLY, januaryThirtyFirst);
    assertThat(februaryEnd).isEqualTo(Instant.parse("2027-02-28T12:00:00Z"));
    assertThat(
            MockBillingCalendar.nextPeriodEnd(
                SubscriptionPlan.MONTHLY, januaryThirtyFirst, februaryEnd))
        .isEqualTo(Instant.parse("2027-03-31T12:00:00Z"));

    Instant januaryThirtieth = Instant.parse("2027-01-30T12:00:00Z");
    assertThat(MockBillingCalendar.firstPeriodEnd(SubscriptionPlan.MONTHLY, januaryThirtieth))
        .isEqualTo(Instant.parse("2027-02-28T12:00:00Z"));

    Instant marchThirtyFirst = Instant.parse("2027-03-31T12:00:00Z");
    assertThat(MockBillingCalendar.firstPeriodEnd(SubscriptionPlan.MONTHLY, marchThirtyFirst))
        .isEqualTo(Instant.parse("2027-04-30T12:00:00Z"));

    Instant leapDay = Instant.parse("2024-02-29T12:00:00Z");
    Instant nonLeap = MockBillingCalendar.firstPeriodEnd(SubscriptionPlan.YEARLY, leapDay);
    assertThat(nonLeap).isEqualTo(Instant.parse("2025-02-28T12:00:00Z"));
    Instant laterLeap =
        MockBillingCalendar.nextPeriodEnd(
            SubscriptionPlan.YEARLY, leapDay, Instant.parse("2027-02-28T12:00:00Z"));
    assertThat(laterLeap).isEqualTo(Instant.parse("2028-02-29T12:00:00Z"));

    Instant december = Instant.parse("2026-12-15T08:00:00Z");
    assertThat(MockBillingCalendar.firstPeriodEnd(SubscriptionPlan.MONTHLY, december))
        .isEqualTo(Instant.parse("2027-01-15T08:00:00Z"));
    assertThat(MockBillingCalendar.firstPeriodEnd(SubscriptionPlan.YEARLY, december))
        .isEqualTo(Instant.parse("2027-12-15T08:00:00Z"));
  }

  @Test
  void lifetimeHasNoBillingPeriod() {
    assertThatThrownBy(() -> MockBillingCalendar.monthsPerPeriod(SubscriptionPlan.LIFETIME))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
