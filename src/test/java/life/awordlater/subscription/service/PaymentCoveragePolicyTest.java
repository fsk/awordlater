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
  private static final Instant MAY = Instant.parse("2026-05-01T00:00:00Z");
  private static final Instant JUN = Instant.parse("2026-06-01T00:00:00Z");

  @Test
  void remainingCurrentPeriodSurvivesAFullyRefundedFutureRenewal() {
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false);
    PaymentCoverage february = coverage(FEB, MAR, SubscriptionPlan.MONTHLY, true);
    var remaining = PaymentCoveragePolicy.remainingPeriods(List.of(january, february));
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-01-31T00:00:00Z")))
        .isTrue();
    assertThat(PaymentCoveragePolicy.covers(remaining, FEB)).isFalse();
  }

  @Test
  void refundedCurrentPeriodDoesNotGrantAFuturePeriodBeforeItsStart() {
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, true);
    PaymentCoverage february = coverage(FEB, MAR, SubscriptionPlan.YEARLY, false);
    var remaining = PaymentCoveragePolicy.remainingPeriods(List.of(january, february));
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-01-20T00:00:00Z")))
        .isFalse();
    assertThat(PaymentCoveragePolicy.covers(remaining, FEB)).isTrue();
  }

  @Test
  void disconnectedPeriodsDoNotMergeAcrossAnUnpaidGap() {
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false);
    PaymentCoverage march = coverage(MAR, APR, SubscriptionPlan.MONTHLY, false);
    var remaining = PaymentCoveragePolicy.remainingPeriods(List.of(january, march));
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-01-15T00:00:00Z")))
        .isTrue();
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-02-15T00:00:00Z")))
        .isFalse();
    assertThat(PaymentCoveragePolicy.covers(remaining, MAR)).isTrue();
  }

  @Test
  void twoAndThreeGapsStayIndependent() {
    var remaining =
        PaymentCoveragePolicy.remainingPeriods(
            List.of(
                coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false),
                coverage(FEB, MAR, SubscriptionPlan.MONTHLY, true),
                coverage(MAR, APR, SubscriptionPlan.MONTHLY, false),
                coverage(APR, MAY, SubscriptionPlan.MONTHLY, true),
                coverage(MAY, JUN, SubscriptionPlan.MONTHLY, false)));
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-01-15T00:00:00Z")))
        .isTrue();
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-02-15T00:00:00Z")))
        .isFalse();
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-03-15T00:00:00Z")))
        .isTrue();
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-04-15T00:00:00Z")))
        .isFalse();
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-05-15T00:00:00Z")))
        .isTrue();
  }

  @Test
  void contiguousPaidPlanChangeKeepsTheFuturePlanPending() {
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false);
    PaymentCoverage yearly =
        coverage(FEB, Instant.parse("2027-02-01T00:00:00Z"), SubscriptionPlan.YEARLY, false);
    var envelope =
        PaymentCoveragePolicy.envelope(
            List.of(january, yearly), Instant.parse("2026-01-31T00:00:00Z"));
    assertThat(envelope.plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(envelope.pendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);
    assertThat(envelope.pendingPlanEffectiveAt()).isEqualTo(FEB);
    assertThat(envelope.pendingPlanConfirmed()).isTrue();
    assertThat(envelope.expiresAt()).isEqualTo(Instant.parse("2027-02-01T00:00:00Z"));
  }

  @Test
  void exactBoundariesUseHalfOpenCoverage() {
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false);
    assertThat(january.covers(JAN)).isTrue();
    assertThat(january.covers(FEB)).isFalse();
    assertThat(PaymentCoveragePolicy.covers(List.of(january), FEB)).isFalse();
    assertThat(PaymentCoveragePolicy.remainingPeriods(List.of()).isEmpty()).isTrue();
  }

  @Test
  void firstFinalConsecutiveAndAllRefundedPeriodsStayUncovered() {
    var firstRefunded =
        PaymentCoveragePolicy.remainingPeriods(
            List.of(
                coverage(JAN, FEB, SubscriptionPlan.MONTHLY, true),
                coverage(FEB, MAR, SubscriptionPlan.MONTHLY, false)));
    assertThat(PaymentCoveragePolicy.covers(firstRefunded, JAN)).isFalse();
    assertThat(PaymentCoveragePolicy.covers(firstRefunded, FEB)).isTrue();

    var finalRefunded =
        PaymentCoveragePolicy.remainingPeriods(
            List.of(
                coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false),
                coverage(FEB, MAR, SubscriptionPlan.MONTHLY, true)));
    assertThat(PaymentCoveragePolicy.covers(finalRefunded, Instant.parse("2026-01-15T00:00:00Z")))
        .isTrue();
    assertThat(PaymentCoveragePolicy.covers(finalRefunded, FEB)).isFalse();

    var consecutive =
        PaymentCoveragePolicy.remainingPeriods(
            List.of(
                coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false),
                coverage(FEB, MAR, SubscriptionPlan.MONTHLY, true),
                coverage(MAR, APR, SubscriptionPlan.MONTHLY, true),
                coverage(APR, MAY, SubscriptionPlan.MONTHLY, false)));
    assertThat(PaymentCoveragePolicy.covers(consecutive, Instant.parse("2026-02-15T00:00:00Z")))
        .isFalse();
    assertThat(PaymentCoveragePolicy.covers(consecutive, Instant.parse("2026-03-15T00:00:00Z")))
        .isFalse();
    assertThat(PaymentCoveragePolicy.covers(consecutive, APR)).isTrue();

    var allRefunded =
        PaymentCoveragePolicy.remainingPeriods(
            List.of(
                coverage(JAN, FEB, SubscriptionPlan.MONTHLY, true),
                coverage(FEB, MAR, SubscriptionPlan.MONTHLY, true)));
    assertThat(allRefunded).isEmpty();
    assertThat(PaymentCoveragePolicy.hasUnendedCoverage(allRefunded, JAN)).isFalse();
  }

  @Test
  void futureOnlyHistoricalOnlyAndManyGapsStayIndependent() {
    var futureOnly =
        PaymentCoveragePolicy.remainingPeriods(
            List.of(coverage(MAR, APR, SubscriptionPlan.MONTHLY, false)));
    assertThat(PaymentCoveragePolicy.covers(futureOnly, JAN)).isFalse();
    assertThat(PaymentCoveragePolicy.covers(futureOnly, MAR)).isTrue();
    assertThat(PaymentCoveragePolicy.hasUnendedCoverage(futureOnly, JAN)).isTrue();

    var historicalOnly =
        PaymentCoveragePolicy.remainingPeriods(
            List.of(coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false)));
    assertThat(PaymentCoveragePolicy.covers(historicalOnly, Instant.parse("2026-01-15T00:00:00Z")))
        .isTrue();
    assertThat(PaymentCoveragePolicy.hasUnendedCoverage(historicalOnly, MAR)).isFalse();

    Instant jul = Instant.parse("2026-07-01T00:00:00Z");
    Instant aug = Instant.parse("2026-08-01T00:00:00Z");
    Instant sep = Instant.parse("2026-09-01T00:00:00Z");
    var many =
        PaymentCoveragePolicy.remainingPeriods(
            List.of(
                coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false),
                coverage(FEB, MAR, SubscriptionPlan.MONTHLY, true),
                coverage(MAR, APR, SubscriptionPlan.YEARLY, false),
                coverage(APR, MAY, SubscriptionPlan.MONTHLY, true),
                coverage(MAY, JUN, SubscriptionPlan.MONTHLY, false),
                coverage(JUN, jul, SubscriptionPlan.MONTHLY, true),
                coverage(jul, aug, SubscriptionPlan.YEARLY, false),
                coverage(aug, sep, SubscriptionPlan.MONTHLY, true)));
    assertThat(PaymentCoveragePolicy.covers(many, Instant.parse("2026-01-15T00:00:00Z"))).isTrue();
    assertThat(PaymentCoveragePolicy.covers(many, Instant.parse("2026-02-15T00:00:00Z"))).isFalse();
    assertThat(PaymentCoveragePolicy.covers(many, Instant.parse("2026-03-15T00:00:00Z"))).isTrue();
    assertThat(PaymentCoveragePolicy.covers(many, Instant.parse("2026-04-15T00:00:00Z"))).isFalse();
    assertThat(PaymentCoveragePolicy.covers(many, Instant.parse("2026-05-15T00:00:00Z"))).isTrue();
    assertThat(PaymentCoveragePolicy.covers(many, Instant.parse("2026-06-15T00:00:00Z"))).isFalse();
    assertThat(PaymentCoveragePolicy.covers(many, Instant.parse("2026-07-15T00:00:00Z"))).isTrue();
    assertThat(PaymentCoveragePolicy.covers(many, Instant.parse("2026-08-15T00:00:00Z"))).isFalse();
  }

  @Test
  void envelopeAndWindowCoverEmptyLifetimeFutureAndUnsortedLaterPeriods() {
    assertThat(PaymentCoveragePolicy.envelope(List.of(), JAN).present()).isFalse();

    PaymentCoverage lifetime =
        new PaymentCoverage(UUID.randomUUID(), JAN, null, SubscriptionPlan.LIFETIME, false);
    var lifetimeEnvelope = PaymentCoveragePolicy.envelope(List.of(lifetime), FEB);
    assertThat(lifetimeEnvelope.present()).isTrue();
    assertThat(lifetimeEnvelope.plan()).isEqualTo(SubscriptionPlan.LIFETIME);
    assertThat(lifetimeEnvelope.expiresAt()).isNull();

    PaymentCoverage march = coverage(MAR, APR, SubscriptionPlan.MONTHLY, false);
    PaymentCoverage may = coverage(MAY, JUN, SubscriptionPlan.YEARLY, false);
    var future = PaymentCoveragePolicy.envelope(List.of(may, march), JAN);
    assertThat(future.plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(future.currentPeriodStart()).isEqualTo(MAR);
    assertThat(future.expiresAt()).isEqualTo(JUN);
    assertThat(
            PaymentCoveragePolicy.covering(
                List.of(march, may), Instant.parse("2026-03-15T00:00:00Z")))
        .isEqualTo(march);
    assertThat(
            PaymentCoveragePolicy.covering(
                List.of(march, may), Instant.parse("2026-04-15T00:00:00Z")))
        .isNull();
  }

  @Test
  void lifetimeCoverageAndUnsortedPeriodsStayDeterministic() {
    PaymentCoverage lifetime =
        new PaymentCoverage(UUID.randomUUID(), JAN, null, SubscriptionPlan.LIFETIME, false);
    assertThat(PaymentCoveragePolicy.covers(List.of(lifetime), FEB)).isTrue();
    PaymentCoverage march = coverage(MAR, APR, SubscriptionPlan.MONTHLY, false);
    PaymentCoverage january = coverage(JAN, FEB, SubscriptionPlan.MONTHLY, false);
    var remaining = PaymentCoveragePolicy.remainingPeriods(List.of(march, january));
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-01-15T00:00:00Z")))
        .isTrue();
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-02-15T00:00:00Z")))
        .isFalse();
    PaymentCoverage laterYearly =
        coverage(FEB, Instant.parse("2027-02-01T00:00:00Z"), SubscriptionPlan.YEARLY, false);
    var contiguous =
        PaymentCoveragePolicy.envelope(
            List.of(laterYearly, january), Instant.parse("2026-01-15T00:00:00Z"));
    assertThat(contiguous.expiresAt()).isEqualTo(Instant.parse("2027-02-01T00:00:00Z"));
    assertThat(contiguous.pendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);
  }

  private static PaymentCoverage coverage(
      Instant start, Instant end, SubscriptionPlan plan, boolean refunded) {
    return new PaymentCoverage(UUID.randomUUID(), start, end, plan, refunded);
  }
}
