package life.awordlater.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.subscription.model.SubscriptionPlan;
import org.junit.jupiter.api.Test;

class PaymentCoveragePolicyTest {

  private static final Instant JAN = Instant.parse("2026-01-01T00:00:00Z");
  private static final Instant FEB = Instant.parse("2026-02-01T00:00:00Z");
  private static final Instant MAR = Instant.parse("2026-03-01T00:00:00Z");
  private static final Instant APR = Instant.parse("2026-04-01T00:00:00Z");

  @Test
  void remainingCurrentPeriodSurvivesAFullyRefundedFutureRenewal() {
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false);
    PaymentCoverage february = coverage(FEB, MAR, SubscriptionPlan.MONTHLY, true);
    var window =
        PaymentCoveragePolicy.remainingWindow(
            List.of(january, february), Instant.parse("2026-01-31T00:00:00Z"));
    assertThat(window.present()).isTrue();
    assertThat(window.plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(window.startedAt()).isEqualTo(JAN);
    assertThat(window.expiresAt()).isEqualTo(FEB);
    assertThat(window.pendingPlan()).isNull();
  }

  @Test
  void refundedCurrentPeriodDoesNotGrantAFuturePeriodBeforeItsStart() {
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, true);
    PaymentCoverage february = coverage(FEB, MAR, SubscriptionPlan.YEARLY, false);
    var window =
        PaymentCoveragePolicy.remainingWindow(
            List.of(january, february), Instant.parse("2026-01-20T00:00:00Z"));
    assertThat(window.startedAt()).isEqualTo(FEB);
    assertThat(window.expiresAt()).isEqualTo(MAR);
    assertThat(window.plan()).isEqualTo(SubscriptionPlan.YEARLY);
  }

  @Test
  void disconnectedPeriodsDoNotMergeAcrossAnUnpaidGap() {
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false);
    PaymentCoverage march = coverage(MAR, APR, SubscriptionPlan.MONTHLY, false);
    var duringJanuary =
        PaymentCoveragePolicy.remainingWindow(
            List.of(january, march), Instant.parse("2026-01-15T00:00:00Z"));
    assertThat(duringJanuary.expiresAt()).isEqualTo(APR);
    assertThat(duringJanuary.coverageGapStartAt()).isEqualTo(FEB);
    assertThat(duringJanuary.coverageGapEndAt()).isEqualTo(MAR);
    var duringGap =
        PaymentCoveragePolicy.remainingWindow(
            List.of(january, march), Instant.parse("2026-02-15T00:00:00Z"));
    assertThat(duringGap.startedAt()).isEqualTo(MAR);
    assertThat(duringGap.expiresAt()).isEqualTo(APR);
  }

  @Test
  void contiguousPaidPlanChangeKeepsTheFuturePlanPending() {
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false);
    PaymentCoverage yearly =
        coverage(FEB, Instant.parse("2027-02-01T00:00:00Z"), SubscriptionPlan.YEARLY, false);
    var window =
        PaymentCoveragePolicy.remainingWindow(
            List.of(january, yearly), Instant.parse("2026-01-31T00:00:00Z"));
    assertThat(window.plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(window.pendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);
    assertThat(window.pendingPlanEffectiveAt()).isEqualTo(FEB);
    assertThat(window.pendingPlanConfirmed()).isTrue();
    assertThat(window.expiresAt()).isEqualTo(Instant.parse("2027-02-01T00:00:00Z"));
  }

  @Test
  void exactBoundariesUseHalfOpenCoverage() {
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false);
    assertThat(january.covers(JAN)).isTrue();
    assertThat(january.covers(FEB)).isFalse();
    assertThat(PaymentCoveragePolicy.remainingWindow(List.of(january), FEB).present()).isFalse();
    assertThat(PaymentCoveragePolicy.remainingWindow(List.of(), JAN).present()).isFalse();
  }

  @Test
  void lifetimeCoverageAndUnsortedPeriodsStayDeterministic() {
    PaymentCoverage lifetime =
        new PaymentCoverage(UUID.randomUUID(), JAN, null, SubscriptionPlan.LIFETIME, false);
    var window = PaymentCoveragePolicy.remainingWindow(List.of(lifetime), FEB);
    assertThat(window.plan()).isEqualTo(SubscriptionPlan.LIFETIME);
    assertThat(window.expiresAt()).isNull();
    PaymentCoverage march = coverage(MAR, APR, SubscriptionPlan.MONTHLY, false);
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false);
    var unsorted =
        PaymentCoveragePolicy.remainingWindow(
            List.of(march, january), Instant.parse("2026-01-15T00:00:00Z"));
    assertThat(unsorted.startedAt()).isEqualTo(JAN);
    assertThat(unsorted.coverageGapStartAt()).isEqualTo(FEB);
    PaymentCoverage laterYearly =
        coverage(FEB, Instant.parse("2027-02-01T00:00:00Z"), SubscriptionPlan.YEARLY, false);
    var contiguous =
        PaymentCoveragePolicy.remainingWindow(
            List.of(laterYearly, january), Instant.parse("2026-01-15T00:00:00Z"));
    assertThat(contiguous.expiresAt()).isEqualTo(Instant.parse("2027-02-01T00:00:00Z"));
    assertThat(contiguous.pendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);
    PaymentCoverage lifetimeAfter =
        new PaymentCoverage(UUID.randomUUID(), FEB, null, SubscriptionPlan.LIFETIME, false);
    var withLifetime =
        PaymentCoveragePolicy.remainingWindow(
            List.of(january, lifetimeAfter), Instant.parse("2026-01-15T00:00:00Z"));
    assertThat(withLifetime.plan()).isEqualTo(SubscriptionPlan.LIFETIME);
  }

  private static PaymentCoverage coverage(
      Instant start, Instant end, SubscriptionPlan plan, boolean refunded) {
    return new PaymentCoverage(UUID.randomUUID(), start, end, plan, refunded);
  }
}
