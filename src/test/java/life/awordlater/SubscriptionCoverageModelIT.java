package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.MockBillingCalendar;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionStatus;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import life.awordlater.subscription.provider.MockPaymentProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionPurchaseRequestService;
import life.awordlater.subscription.service.SubscriptionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
@Import(MutableClockConfiguration.class)
class SubscriptionCoverageModelIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionService subscriptions;
  @Autowired SubscriptionPurchaseRequestService purchaseRequests;
  @Autowired SubscriptionRepository subscriptionRows;
  @Autowired EntitlementService entitlements;
  @Autowired MockPaymentProvider mockPayments;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired MutableClockConfiguration.MutableClock clock;

  @BeforeEach
  void resetClock() {
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
  }

  @Test
  void alternatingPaidAndRefundedMonthsGrantOnlyPaidCoverage() {
    Periods periods = fiveMonthlyPeriods();
    subscriptions.refundFull(periods.ownerId(), periods.payment(1));
    subscriptions.refundFull(periods.ownerId(), periods.payment(3));

    assertPremium(periods.ownerId(), periods.start(0), true);
    assertPremium(periods.ownerId(), midpoint(periods.start(0), periods.end(0)), true);
    assertPremium(periods.ownerId(), periods.end(0).minusNanos(1_000), true);
    assertPremium(periods.ownerId(), periods.start(1), false);
    assertPremium(periods.ownerId(), midpoint(periods.start(1), periods.end(1)), false);
    assertPremium(periods.ownerId(), periods.start(2), true);
    assertPremium(periods.ownerId(), midpoint(periods.start(2), periods.end(2)), true);
    assertPremium(periods.ownerId(), periods.start(3), false);
    assertPremium(periods.ownerId(), midpoint(periods.start(3), periods.end(3)), false);
    assertPremium(periods.ownerId(), periods.start(4), true);
    assertPremium(periods.ownerId(), midpoint(periods.start(4), periods.end(4)), true);
    assertPremium(periods.ownerId(), periods.end(4), false);
  }

  @Test
  void renewalAfterHistoricalRefundDoesNotRestoreTheRefundedGap() {
    Periods periods = threeMonthlyPeriods();
    clock.setInstant(periods.start(0).plusSeconds(60));
    subscriptions.refundFull(periods.ownerId(), periods.payment(1));
    clock.setInstant(periods.end(2));
    subscriptions.renew(periods.ownerId());

    assertPremium(periods.ownerId(), midpoint(periods.start(0), periods.end(0)), true);
    assertPremium(periods.ownerId(), midpoint(periods.start(1), periods.end(1)), false);
    assertPremium(periods.ownerId(), midpoint(periods.start(2), periods.end(2)), true);
    Instant fourthStart = occupying(periods.ownerId()).getCurrentPeriodStart();
    Instant fourthEnd = occupying(periods.ownerId()).getExpiresAt();
    assertPremium(periods.ownerId(), midpoint(fourthStart, fourthEnd), true);
  }

  @Test
  void historicalRefundDuringGraceKeepsTheOriginalGraceDeadline() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "g1-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    subscriptions.renew(ownerId);
    Instant secondEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(secondEnd);
    subscriptions.failRenewal(ownerId);
    Instant graceUntil = occupying(ownerId).getGracePeriodUntil();
    String january = purchaseTransactionId(ownerId);
    clock.setInstant(secondEnd.plusSeconds(24 * 60 * 60));
    subscriptions.refundFull(ownerId, january);

    assertThat(occupying(ownerId).getStatus()).isEqualTo(SubscriptionStatus.GRACE_PERIOD);
    assertThat(occupying(ownerId).getGracePeriodUntil()).isEqualTo(graceUntil);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    clock.setInstant(graceUntil);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
  }

  @Test
  void expiredSubscriptionRefundRecordsHistoryWithoutReactivation() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "ex-" + ownerId, SubscriptionPlan.MONTHLY);
    String purchase = purchaseTransactionId(ownerId);
    Instant end = occupying(ownerId).getExpiresAt();
    clock.setInstant(end);
    transactions.executeWithoutResult(
        status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow().expire(end));
    var result = subscriptions.refundFull(ownerId, purchase);
    assertThat(result.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(statusOf(ownerId)).isEqualTo("EXPIRED");
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    assertThat(refundCount(ownerId)).isEqualTo(1);
  }

  @Test
  void supersededRecurringRefundDoesNotReactivateWhileLifetimeRemains() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "sup-" + ownerId, SubscriptionPlan.MONTHLY);
    String monthly = purchaseTransactionId(ownerId);
    subscriptions.purchase(ownerId, "life-" + ownerId, SubscriptionPlan.LIFETIME);
    subscriptions.refundFull(ownerId, monthly);

    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.LIFETIME);
    assertThat(statusOfSuperseded(ownerId)).isEqualTo("SUPERSEDED");
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
  }

  @Test
  void refundAtExactCoverageBoundariesIsDeterministic() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "bd-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant start = occupying(ownerId).getStartedAt();
    Instant end = occupying(ownerId).getExpiresAt();
    String purchase = purchaseTransactionId(ownerId);
    clock.setInstant(start);
    subscriptions.refundPartial(ownerId, purchase, "bd-start", "1.0000");
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    clock.setInstant(end.minusNanos(1_000));
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    clock.setInstant(end);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
  }

  @Test
  void yearlyToMonthlyAndMonthlyToYearlyPaidTransitionsRemainEffective() {
    UUID monthlyOwner = owner();
    subscriptions.purchase(monthlyOwner, "my-" + monthlyOwner, SubscriptionPlan.MONTHLY);
    subscriptions.schedulePlanChange(monthlyOwner, SubscriptionPlan.YEARLY);
    Instant monthlyEnd = occupying(monthlyOwner).getExpiresAt();
    clock.setInstant(monthlyEnd.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(monthlyOwner);
    clock.setInstant(monthlyEnd);
    assertThat(entitlements.resolve(monthlyOwner).plan()).isEqualTo(SubscriptionPlan.YEARLY);

    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
    UUID yearlyOwner = owner();
    subscriptions.purchase(yearlyOwner, "ym-" + yearlyOwner, SubscriptionPlan.YEARLY);
    subscriptions.schedulePlanChange(yearlyOwner, SubscriptionPlan.MONTHLY);
    Instant yearlyEnd = occupying(yearlyOwner).getExpiresAt();
    clock.setInstant(yearlyEnd.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(yearlyOwner);
    clock.setInstant(yearlyEnd);
    assertThat(entitlements.resolve(yearlyOwner).plan()).isEqualTo(SubscriptionPlan.MONTHLY);
  }

  @Test
  void concurrentPartialRefundsCannotExceedTheOriginalAmount() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "cp-" + ownerId, SubscriptionPlan.MONTHLY);
    String purchase = purchaseTransactionId(ownerId);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    Future<String> first =
        pool.submit(() -> refundPartial(start, ownerId, purchase, "cp-a", "6.0000"));
    Future<String> second =
        pool.submit(() -> refundPartial(start, ownerId, purchase, "cp-b", "6.0000"));
    start.countDown();
    List<String> outcomes =
        List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
    pool.shutdownNow();
    assertThat(outcomes.stream().filter("APPLIED"::equals).count()).isEqualTo(1);
    assertThat(outcomes.stream().filter("INVALID_REFUND"::equals).count()).isEqualTo(1);
    assertThat(refundCount(ownerId)).isEqualTo(1);
  }

  @Test
  void lifetimeRefundRestoresOnlyUnendedPreviousCoverage() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "lr-m-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant end = occupying(ownerId).getExpiresAt();
    subscriptions.purchase(ownerId, "lr-l-" + ownerId, SubscriptionPlan.LIFETIME);
    String lifetime = latestLifetimeTransactionId(ownerId);
    clock.setInstant(end.minusSeconds(60));
    subscriptions.refundFull(ownerId, lifetime);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.MONTHLY);
  }

  private String refundPartial(
      CountDownLatch start, UUID ownerId, String purchase, String requestId, String amount)
      throws InterruptedException {
    start.await(5, TimeUnit.SECONDS);
    try {
      return subscriptions.refundPartial(ownerId, purchase, requestId, amount).outcome().name();
    } catch (BusinessException exception) {
      return exception.errorCode().name();
    }
  }

  private String refundFull(CountDownLatch start, UUID ownerId, String purchase)
      throws InterruptedException {
    start.await(5, TimeUnit.SECONDS);
    try {
      return subscriptions.refundFull(ownerId, purchase).outcome().name();
    } catch (BusinessException exception) {
      return exception.errorCode().name();
    }
  }

  private Periods fiveMonthlyPeriods() {
    return monthlyPeriods(5);
  }

  private Periods threeMonthlyPeriods() {
    return monthlyPeriods(3);
  }

  private Periods monthlyPeriods(int count) {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "p-" + ownerId, SubscriptionPlan.MONTHLY);
    List<Instant> starts = new ArrayList<>();
    List<Instant> ends = new ArrayList<>();
    List<String> payments = new ArrayList<>();
    starts.add(occupying(ownerId).getStartedAt());
    ends.add(occupying(ownerId).getExpiresAt());
    payments.add(purchaseTransactionId(ownerId));
    for (int i = 1; i < count; i++) {
      clock.setInstant(ends.get(i - 1));
      subscriptions.renew(ownerId);
      starts.add(occupying(ownerId).getCurrentPeriodStart());
      ends.add(occupying(ownerId).getExpiresAt());
      payments.add(latestRenewalTransactionId(ownerId));
    }
    clock.setInstant(starts.getLast().plusSeconds(60));
    return new Periods(ownerId, starts, ends, payments);
  }

  @Test
  void oneTwoThreeAndManyGapsKeepPaidMonthsIndependent() {
    assertGapPattern(2, List.of(1));
    assertGapPattern(3, List.of(1));
    assertGapPattern(5, List.of(1, 3));
    assertGapPattern(8, List.of(1, 3, 5));
  }

  @Test
  void consecutiveFirstFinalAndAllRefundedPeriodsFollowCoverage() {
    Periods consecutive = monthlyPeriods(4);
    subscriptions.refundFull(consecutive.ownerId(), consecutive.payment(1));
    subscriptions.refundFull(consecutive.ownerId(), consecutive.payment(2));
    assertPremium(consecutive.ownerId(), midpoint(consecutive.start(0), consecutive.end(0)), true);
    assertPremium(consecutive.ownerId(), midpoint(consecutive.start(1), consecutive.end(1)), false);
    assertPremium(consecutive.ownerId(), midpoint(consecutive.start(2), consecutive.end(2)), false);
    assertPremium(consecutive.ownerId(), midpoint(consecutive.start(3), consecutive.end(3)), true);

    Periods first = monthlyPeriods(2);
    subscriptions.refundFull(first.ownerId(), first.payment(0));
    assertPremium(first.ownerId(), midpoint(first.start(0), first.end(0)), false);
    assertPremium(first.ownerId(), midpoint(first.start(1), first.end(1)), true);

    Periods last = monthlyPeriods(2);
    subscriptions.refundFull(last.ownerId(), last.payment(1));
    assertPremium(last.ownerId(), midpoint(last.start(0), last.end(0)), true);
    assertPremium(last.ownerId(), midpoint(last.start(1), last.end(1)), false);

    Periods all = monthlyPeriods(2);
    subscriptions.refundFull(all.ownerId(), all.payment(0));
    subscriptions.refundFull(all.ownerId(), all.payment(1));
    assertPremium(all.ownerId(), midpoint(all.start(0), all.end(0)), false);
    assertPremium(all.ownerId(), midpoint(all.start(1), all.end(1)), false);
    assertThat(statusOf(all.ownerId())).isEqualTo("REFUNDED");
  }

  @Test
  void futureOnlyAndHistoricalOnlyCoverageStayTimeBound() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "fut-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    subscriptions.renew(ownerId);
    String first = purchaseTransactionId(ownerId);
    subscriptions.refundFull(ownerId, first);
    assertPremium(ownerId, firstEnd.minusSeconds(60), false);
    assertPremium(ownerId, firstEnd, true);

    UUID historical = owner();
    subscriptions.purchase(historical, "histp-" + historical, SubscriptionPlan.MONTHLY);
    Instant start = occupying(historical).getStartedAt();
    Instant end = occupying(historical).getExpiresAt();
    assertPremium(historical, midpoint(start, end), true);
    clock.setInstant(end);
    transactions.executeWithoutResult(
        status -> subscriptionRows.findOccupyingByOwnerId(historical).orElseThrow().expire(end));
    assertThat(entitlements.resolve(historical).isPremium()).isFalse();
  }

  @Test
  void alternatingMonthlyAndYearlyPeriodsStayIndependentAfterRefunds() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "mix-" + ownerId, SubscriptionPlan.MONTHLY);
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY);
    Instant monthlyEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(monthlyEnd);
    subscriptions.renew(ownerId);
    Instant yearlyEnd = occupying(ownerId).getExpiresAt();
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.MONTHLY);
    clock.setInstant(yearlyEnd);
    subscriptions.renew(ownerId);
    String yearly = renewalTransactionIdStartingAt(ownerId, monthlyEnd);
    subscriptions.refundFull(ownerId, yearly);
    assertPremium(ownerId, midpoint(occupyingStart(ownerId), monthlyEnd), true);
    clock.setInstant(monthlyEnd);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    clock.setInstant(yearlyEnd);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void renewalAfterCurrentFutureAndMultipleGapsPreservesRefundedPeriods() {
    Periods current = monthlyPeriods(2);
    Instant januaryStart = current.start(0);
    Instant januaryEnd = current.end(0);
    Instant februaryStart = current.start(1);
    Instant februaryEnd = current.end(1);
    String refundedFebruary = current.payment(1);
    String refundedFebruaryEvent = latestRenewalEventId(current.ownerId());
    int paymentsBeforeRepurchase = paymentCount(current.ownerId());
    subscriptions.refundFull(current.ownerId(), refundedFebruary);
    assertThat(statusOf(current.ownerId())).isEqualTo("ACTIVE");
    assertThat(refundedAmountFor(current.ownerId(), refundedFebruary))
        .isEqualByComparingTo("9.9900");
    clock.setInstant(februaryStart);
    var repurchase = subscriptions.renew(current.ownerId());
    String purchasedFebruary =
        unrefundedRenewalTransactionId(current.ownerId(), februaryStart, februaryEnd);
    String purchasedFebruaryEvent =
        unrefundedRenewalEventId(current.ownerId(), februaryStart, februaryEnd);
    assertThat(repurchase.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(paymentCount(current.ownerId())).isEqualTo(paymentsBeforeRepurchase + 1);
    assertThat(purchasedFebruary).isNotEqualTo(refundedFebruary);
    assertThat(purchasedFebruaryEvent).isNotEqualTo(refundedFebruaryEvent);
    assertThat(refundedAmountFor(current.ownerId(), refundedFebruary))
        .isEqualByComparingTo("9.9900");
    assertThat(appliedAmount(current.ownerId(), purchasedFebruary)).isEqualByComparingTo("9.9900");
    assertThat(occupying(current.ownerId()).getCurrentPeriodStart()).isEqualTo(februaryStart);
    assertThat(occupying(current.ownerId()).getExpiresAt()).isEqualTo(februaryEnd);
    assertPremium(current.ownerId(), midpoint(januaryStart, januaryEnd), true);
    assertPremium(current.ownerId(), midpoint(februaryStart, februaryEnd), true);
    clock.setInstant(februaryEnd);
    assertThat(entitlements.resolve(current.ownerId()).isPremium()).isFalse();
    clock.setInstant(februaryStart.plusSeconds(60));
    var replay =
        subscriptions.apply(
            current.ownerId(), storedRenewal(current.ownerId(), purchasedFebruaryEvent));
    assertThat(replay.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(paymentCount(current.ownerId())).isEqualTo(paymentsBeforeRepurchase + 1);

    UUID futureOwner = owner();
    subscriptions.purchase(futureOwner, "futr-" + futureOwner, SubscriptionPlan.MONTHLY);
    Instant futureBoundary = occupying(futureOwner).getExpiresAt();
    Instant januaryStartFuture = occupying(futureOwner).getStartedAt();
    clock.setInstant(futureBoundary.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(futureOwner);
    Instant futureEnd = occupying(futureOwner).getExpiresAt();
    String futurePayment = latestRenewalTransactionId(futureOwner);
    subscriptions.refundFull(futureOwner, futurePayment);
    assertThat(entitlements.resolve(futureOwner).isPremium()).isTrue();
    clock.setInstant(futureBoundary);
    assertThat(entitlements.resolve(futureOwner).isPremium()).isFalse();
    var futureRepurchase = subscriptions.renew(futureOwner);
    assertThat(futureRepurchase.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(latestRenewalTransactionId(futureOwner)).isNotEqualTo(futurePayment);
    clock.setInstant(midpoint(futureBoundary, futureEnd));
    assertThat(entitlements.resolve(futureOwner).isPremium()).isTrue();
    clock.setInstant(futureEnd);
    assertThat(entitlements.resolve(futureOwner).isPremium()).isFalse();
    clock.setInstant(midpoint(januaryStartFuture, futureBoundary));
    assertThat(entitlements.resolve(futureOwner).isPremium()).isTrue();

    Periods many = monthlyPeriods(5);
    subscriptions.refundFull(many.ownerId(), many.payment(1));
    subscriptions.refundFull(many.ownerId(), many.payment(3));
    clock.setInstant(many.end(4));
    subscriptions.renew(many.ownerId());
    assertPremium(many.ownerId(), midpoint(many.start(1), many.end(1)), false);
    assertPremium(many.ownerId(), midpoint(many.start(3), many.end(3)), false);
    Instant nextStart = occupying(many.ownerId()).getCurrentPeriodStart();
    Instant nextEnd = occupying(many.ownerId()).getExpiresAt();
    clock.setInstant(nextEnd);
    var next = subscriptions.renew(many.ownerId());
    assertThat(next.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertPremium(many.ownerId(), midpoint(nextStart, nextEnd), true);
  }

  @Test
  void earlyRenewalAfterPartialRefundAndRefundRenewalOrderKeepGaps() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "er-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant end = occupying(ownerId).getExpiresAt();
    String purchase = purchaseTransactionId(ownerId);
    subscriptions.refundPartial(ownerId, purchase, "er-part", "1.0000");
    clock.setInstant(end.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();

    Periods ordered = monthlyPeriods(2);
    clock.setInstant(ordered.end(1));
    subscriptions.renew(ordered.ownerId());
    subscriptions.refundFull(ordered.ownerId(), ordered.payment(0));
    assertPremium(ordered.ownerId(), midpoint(ordered.start(0), ordered.end(0)), false);
    assertPremium(ordered.ownerId(), midpoint(ordered.start(1), ordered.end(1)), true);

    Periods reverse = monthlyPeriods(2);
    subscriptions.refundFull(reverse.ownerId(), reverse.payment(0));
    clock.setInstant(reverse.end(1));
    subscriptions.renew(reverse.ownerId());
    assertPremium(reverse.ownerId(), midpoint(reverse.start(0), reverse.end(0)), false);
    assertPremium(reverse.ownerId(), midpoint(reverse.start(1), reverse.end(1)), true);
  }

  @Test
  void monthlyToYearlyTransitionAfterRefundKeepsTheRefundedGap() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "mty-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    subscriptions.renew(ownerId);
    subscriptions.refundFull(ownerId, purchaseTransactionId(ownerId));
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY);
    clock.setInstant(occupying(ownerId).getExpiresAt());
    subscriptions.renew(ownerId);
    assertPremium(ownerId, firstEnd.minusSeconds(60), false);
    clock.setInstant(occupying(ownerId).getCurrentPeriodStart());
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.YEARLY);
  }

  @Test
  void graceIsolationAndUnderlyingPaymentRefundFollowDocumentedRules() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "gp-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    subscriptions.renew(ownerId);
    Instant secondEnd = occupying(ownerId).getExpiresAt();
    String january = purchaseTransactionId(ownerId);
    String february = latestRenewalTransactionId(ownerId);
    clock.setInstant(secondEnd);
    subscriptions.failRenewal(ownerId);
    Instant graceUntil = occupying(ownerId).getGracePeriodUntil();
    subscriptions.failRenewal(ownerId);
    assertThat(occupying(ownerId).getGracePeriodUntil()).isEqualTo(graceUntil);

    clock.setInstant(secondEnd);
    subscriptions.refundPartial(ownerId, january, "gp-part", "1.0000");
    assertThat(occupying(ownerId).getGracePeriodUntil()).isEqualTo(graceUntil);
    subscriptions.refundFull(ownerId, january);
    assertThat(occupying(ownerId).getStatus()).isEqualTo(SubscriptionStatus.GRACE_PERIOD);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();

    clock.setInstant(graceUntil.minusSeconds(1));
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    clock.setInstant(graceUntil);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();

    UUID underlying = owner();
    subscriptions.purchase(underlying, "ug-" + underlying, SubscriptionPlan.MONTHLY);
    Instant end = occupying(underlying).getExpiresAt();
    String payment = purchaseTransactionId(underlying);
    clock.setInstant(end);
    subscriptions.failRenewal(underlying);
    subscriptions.refundFull(underlying, payment);
    assertThat(entitlements.resolve(underlying).isPremium()).isFalse();
    assertThat(statusOf(underlying)).isEqualTo("REFUNDED");

    UUID recovered = owner();
    subscriptions.purchase(recovered, "rg-" + recovered, SubscriptionPlan.MONTHLY);
    Instant recoveredEnd = occupying(recovered).getExpiresAt();
    clock.setInstant(recoveredEnd);
    subscriptions.failRenewal(recovered);
    clock.setInstant(recoveredEnd.plusSeconds(60));
    subscriptions.renew(recovered);
    assertThat(occupying(recovered).getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(entitlements.resolve(recovered).isPremium()).isTrue();

    UUID cancelled = owner();
    subscriptions.purchase(cancelled, "cg-" + cancelled, SubscriptionPlan.MONTHLY);
    subscriptions.cancelAutoRenewal(cancelled);
    clock.setInstant(occupying(cancelled).getExpiresAt());
    assertThat(statusOf(cancelled)).isEqualTo("ACTIVE");
    assertThat(entitlements.resolve(cancelled).isPremium()).isFalse();
  }

  @Test
  void expiredYearlyPartialAndHistoricalRefundsStayFinancialOnly() {
    UUID yearly = owner();
    subscriptions.purchase(yearly, "ey-" + yearly, SubscriptionPlan.YEARLY);
    String yearlyPayment = purchaseTransactionId(yearly);
    Instant yearlyEnd = occupying(yearly).getExpiresAt();
    clock.setInstant(yearlyEnd);
    transactions.executeWithoutResult(
        status -> subscriptionRows.findOccupyingByOwnerId(yearly).orElseThrow().expire(yearlyEnd));
    subscriptions.refundPartial(yearly, yearlyPayment, "ey-a", "10.0000");
    subscriptions.refundPartial(yearly, yearlyPayment, "ey-b", "10.0000");
    assertThat(statusOf(yearly)).isEqualTo("EXPIRED");
    assertThat(refundCount(yearly)).isEqualTo(2);
    var duplicate = subscriptions.refundPartial(yearly, yearlyPayment, "ey-a", "10.0000");
    assertThat(duplicate.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);

    UUID expired = owner();
    subscriptions.purchase(expired, "ea-" + expired, SubscriptionPlan.MONTHLY);
    String expiredPayment = purchaseTransactionId(expired);
    Instant expiredEnd = occupying(expired).getExpiresAt();
    clock.setInstant(expiredEnd);
    transactions.executeWithoutResult(
        status ->
            subscriptionRows.findOccupyingByOwnerId(expired).orElseThrow().expire(expiredEnd));
    subscriptions.purchase(expired, "ea2-" + expired, SubscriptionPlan.MONTHLY);
    subscriptions.refundFull(expired, expiredPayment);
    assertThat(entitlements.resolve(expired).isPremium()).isTrue();
    assertThat(statusOfExpired(expired)).isEqualTo("EXPIRED");

    UUID lifetime = owner();
    subscriptions.purchase(lifetime, "el-" + lifetime, SubscriptionPlan.MONTHLY);
    String monthly = purchaseTransactionId(lifetime);
    Instant monthlyEnd = occupying(lifetime).getExpiresAt();
    clock.setInstant(monthlyEnd);
    transactions.executeWithoutResult(
        status ->
            subscriptionRows.findOccupyingByOwnerId(lifetime).orElseThrow().expire(monthlyEnd));
    subscriptions.purchase(lifetime, "el2-" + lifetime, SubscriptionPlan.LIFETIME);
    subscriptions.refundFull(lifetime, monthly);
    assertThat(entitlements.resolve(lifetime).plan()).isEqualTo(SubscriptionPlan.LIFETIME);

    UUID other = owner();
    assertThatThrownBy(() -> subscriptions.refundFull(other, expiredPayment))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_NOT_FOUND);
    assertThatThrownBy(
            () -> subscriptions.refundPartial(yearly, yearlyPayment, "ey-over", "80.0000"))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.INVALID_REFUND);

    UUID revoked = owner();
    subscriptions.purchase(revoked, "rv-" + revoked, SubscriptionPlan.MONTHLY);
    String revokedPayment = purchaseTransactionId(revoked);
    subscriptions.revoke(revoked);
    subscriptions.refundFull(revoked, revokedPayment);
    assertThat(statusOf(revoked)).isEqualTo("REVOKED");
    assertThat(entitlements.resolve(revoked).isPremium()).isFalse();
  }

  @Test
  void supersededRefundsAndLifetimeRestorationRespectRemainingCoverage() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "ss-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    subscriptions.renew(ownerId);
    String first = purchaseTransactionId(ownerId);
    String second = latestRenewalTransactionId(ownerId);
    subscriptions.purchase(ownerId, "sl-" + ownerId, SubscriptionPlan.LIFETIME);
    subscriptions.refundPartial(ownerId, first, "ss-part", "1.0000");
    subscriptions.refundFull(ownerId, first);
    assertThat(statusOfSuperseded(ownerId)).isEqualTo("SUPERSEDED");
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.LIFETIME);

    String lifetime = latestLifetimeTransactionId(ownerId);
    var replay = subscriptions.refundFull(ownerId, lifetime);
    assertThat(replay.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    var replayed = subscriptions.refundFull(ownerId, lifetime);
    assertThat(replayed.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(occupying(ownerId).isAutoRenewEnabled()).isFalse();

    UUID expiredPrev = owner();
    subscriptions.purchase(expiredPrev, "se-" + expiredPrev, SubscriptionPlan.MONTHLY);
    Instant end = occupying(expiredPrev).getExpiresAt();
    subscriptions.purchase(expiredPrev, "sel-" + expiredPrev, SubscriptionPlan.LIFETIME);
    clock.setInstant(end);
    String life = latestLifetimeTransactionId(expiredPrev);
    subscriptions.refundFull(expiredPrev, life);
    assertThat(entitlements.resolve(expiredPrev).isPremium()).isFalse();

    UUID futurePrev = owner();
    subscriptions.purchase(futurePrev, "sf-" + futurePrev, SubscriptionPlan.MONTHLY);
    Instant monthlyEnd = occupying(futurePrev).getExpiresAt();
    clock.setInstant(monthlyEnd);
    subscriptions.renew(futurePrev);
    String current = purchaseTransactionId(futurePrev);
    subscriptions.purchase(futurePrev, "sfl-" + futurePrev, SubscriptionPlan.LIFETIME);
    subscriptions.refundFull(futurePrev, current);
    clock.setInstant(monthlyEnd.minusSeconds(60));
    subscriptions.refundFull(futurePrev, latestLifetimeTransactionId(futurePrev));
    assertThat(entitlements.resolve(futurePrev).isPremium()).isFalse();
    clock.setInstant(monthlyEnd);
    assertThat(entitlements.resolve(futurePrev).isPremium()).isTrue();
    assertThat(second).isNotBlank();
  }

  @Test
  void refundBoundariesPartialFullAndContradictoryDuplicatesStayExact() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "rb-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant start = occupying(ownerId).getStartedAt();
    Instant end = occupying(ownerId).getExpiresAt();
    String purchase = purchaseTransactionId(ownerId);
    clock.setInstant(start);
    subscriptions.refundFull(ownerId, purchase);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();

    UUID later = owner();
    subscriptions.purchase(later, "re-" + later, SubscriptionPlan.MONTHLY);
    Instant laterEnd = occupying(later).getExpiresAt();
    String laterPayment = purchaseTransactionId(later);
    clock.setInstant(laterEnd.minusNanos(1_000));
    subscriptions.refundFull(later, laterPayment);
    assertThat(entitlements.resolve(later).isPremium()).isFalse();
    clock.setInstant(laterEnd);
    assertThat(entitlements.resolve(later).isPremium()).isFalse();

    UUID conflict = owner();
    subscriptions.purchase(conflict, "cf-" + conflict, SubscriptionPlan.MONTHLY);
    VerifiedPaymentEvent original =
        SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, conflict, "cf-" + conflict);
    VerifiedPaymentEvent contradictory =
        new VerifiedPaymentEvent(
            original.provider(),
            "other-" + conflict,
            original.providerSubscriptionId(),
            original.providerTransactionId(),
            null,
            original.eventType(),
            original.plan(),
            original.occurredAt(),
            original.periodStart(),
            original.periodEnd(),
            original.amount().add(new java.math.BigDecimal("1.0000")),
            original.currency());
    assertThatThrownBy(() -> subscriptions.apply(conflict, contradictory))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.EVENT_PAYLOAD_CONFLICT);
  }

  @Test
  void refundExactlyAtCoverageEndRecordsHistoryWithoutGrantingAccess() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "end-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant end = occupying(ownerId).getExpiresAt();
    String purchase = purchaseTransactionId(ownerId);
    clock.setInstant(end);
    subscriptions.refundFull(ownerId, purchase);
    assertThat(refundCount(ownerId)).isEqualTo(1);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    assertThat(occupyingCount(ownerId)).isZero();
  }

  @Test
  void concurrentPartialAndFullRefundsCannotExceedTheOriginalAmount() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "pf-" + ownerId, SubscriptionPlan.MONTHLY);
    String purchase = purchaseTransactionId(ownerId);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    Future<String> partial =
        pool.submit(() -> refundPartial(start, ownerId, purchase, "pf-part", "4.0000"));
    Future<String> full = pool.submit(() -> refundFull(start, ownerId, purchase));
    start.countDown();
    List<String> outcomes =
        List.of(partial.get(10, TimeUnit.SECONDS), full.get(10, TimeUnit.SECONDS));
    pool.shutdownNow();
    boolean fullFirst =
        outcomes.get(1).equals("APPLIED") && outcomes.get(0).equals("INVALID_REFUND");
    boolean partialThenFull =
        outcomes.get(0).equals("APPLIED") && outcomes.get(1).equals("APPLIED");
    assertThat(fullFirst || partialThenFull).isTrue();
    assertThat(refundedAmount(ownerId)).isEqualByComparingTo("9.9900");
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    assertThat(refundCount(ownerId)).isEqualTo(fullFirst ? 1 : 2);
    assertThat(occupyingCount(ownerId)).isZero();
  }

  @Test
  void outOfOrderSupportedRefundDeliveryFollowsCoveragePeriods() {
    Periods periods = monthlyPeriods(3);
    clock.setInstant(midpoint(periods.start(1), periods.end(1)));
    subscriptions.refundFull(periods.ownerId(), periods.payment(2));
    subscriptions.refundFull(periods.ownerId(), periods.payment(0));
    VerifiedPaymentEvent original =
        SubscriptionPersistenceSupport.chargedPurchaseEvent(
            jdbc, periods.ownerId(), "p-" + periods.ownerId());
    assertThat(subscriptions.apply(periods.ownerId(), original).outcome())
        .isEqualTo(EventProcessingOutcome.REPLAYED);
    assertPremium(periods.ownerId(), midpoint(periods.start(0), periods.end(0)), false);
    assertPremium(periods.ownerId(), midpoint(periods.start(1), periods.end(1)), true);
    assertPremium(periods.ownerId(), midpoint(periods.start(2), periods.end(2)), false);

    clock.setInstant(midpoint(periods.start(1), periods.end(1)));
    SubscriptionEntity occupying = occupying(periods.ownerId());
    Instant unmatchedStart = occupying.getExpiresAt();
    Instant unmatchedEnd =
        MockBillingCalendar.nextPeriodEnd(
            SubscriptionPlan.MONTHLY, occupying.getBillingAnchorAt(), unmatchedStart);
    Instant skippedEnd =
        MockBillingCalendar.nextPeriodEnd(
            SubscriptionPlan.MONTHLY, occupying.getBillingAnchorAt(), unmatchedEnd);
    VerifiedPaymentEvent skipped =
        mockPayments.renew(
            occupying.getProviderSubscriptionId(),
            SubscriptionPlan.MONTHLY,
            unmatchedEnd,
            skippedEnd,
            "attempt-skip");
    clock.setInstant(periods.start(1).plusSeconds(60));
    assertThat(subscriptions.apply(periods.ownerId(), skipped).outcome())
        .isEqualTo(EventProcessingOutcome.IGNORED);
    assertThat(occupying(periods.ownerId()).getExpiresAt()).isEqualTo(unmatchedStart);
    assertPremium(periods.ownerId(), midpoint(periods.start(1), periods.end(1)), true);
  }

  @Test
  void claimedUnknownAndChargedPurchasesRecoverWithoutASecondCharge() {
    UUID claimed = owner();
    var reserved =
        purchaseRequests.reserve(
            new PurchaseRequest(claimed, "cl-" + claimed, SubscriptionPlan.MONTHLY));
    purchaseRequests.claim(claimed, "cl-" + claimed, reserved.getAttemptId());
    int invocations = mockPayments.purchaseInvocations();
    assertThatThrownBy(() -> subscriptions.recoverPurchase(claimed, "cl-" + claimed))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
    assertThat(mockPayments.purchaseInvocations()).isEqualTo(invocations);
    assertThat(occupyingCount(claimed)).isZero();

    UUID charged = owner();
    subscriptions.purchase(charged, "ch-" + charged, SubscriptionPlan.MONTHLY);
    jdbc.update(
        "update subscription_purchase_requests set status = 'CHARGED' where owner_id = ?", charged);
    int charges = mockPayments.chargeCount();
    var recovered = subscriptions.recoverPurchase(charged, "ch-" + charged);
    assertThat(recovered.outcome())
        .isIn(EventProcessingOutcome.APPLIED, EventProcessingOutcome.REPLAYED);
    assertThat(mockPayments.chargeCount()).isEqualTo(charges);
    assertThat(entitlements.resolve(charged).isPremium()).isTrue();
  }

  @Test
  void concurrentRenewalRefundCancellationAndLifetimeStayInvariant() throws Exception {
    UUID renewalOwner = owner();
    subscriptions.purchase(renewalOwner, "cr-" + renewalOwner, SubscriptionPlan.MONTHLY);
    Instant end = occupying(renewalOwner).getExpiresAt();
    String payment = purchaseTransactionId(renewalOwner);
    clock.setInstant(end);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    Future<String> renewal = pool.submit(() -> run(start, () -> subscriptions.renew(renewalOwner)));
    Future<String> refund =
        pool.submit(() -> run(start, () -> subscriptions.refundFull(renewalOwner, payment)));
    start.countDown();
    List<String> outcomes =
        List.of(renewal.get(10, TimeUnit.SECONDS), refund.get(10, TimeUnit.SECONDS));
    pool.shutdownNow();
    String renewalOutcome = outcomes.get(0);
    String refundOutcome = outcomes.get(1);
    assertThat(refundOutcome).isEqualTo("APPLIED");
    assertThat(renewalOutcome)
        .isIn(
            "APPLIED",
            "IGNORED",
            "SUBSCRIPTION_CONFLICT",
            "SUBSCRIPTION_NOT_FOUND",
            "RECONCILIATION_REQUIRED");
    assertThat(refundCount(renewalOwner)).isEqualTo(1);
    Integer occupyingRows = occupyingCount(renewalOwner);
    boolean renewalWon = occupyingRows == 1;
    boolean refundWonWithoutRenewal = occupyingRows == 0;
    assertThat(renewalWon || refundWonWithoutRenewal).isTrue();
    if (renewalWon) {
      Instant periodStart = occupying(renewalOwner).getCurrentPeriodStart();
      Instant periodEnd = occupying(renewalOwner).getExpiresAt();
      assertThat(renewalOutcome).isEqualTo("APPLIED");
      assertThat(periodStart).isEqualTo(end);
      assertThat(periodEnd).isAfter(periodStart);
      assertThat(paymentCount(renewalOwner)).isEqualTo(2);
      clock.setInstant(periodStart.plusSeconds(60));
      assertThat(entitlements.resolve(renewalOwner).isPremium()).isTrue();
      clock.setInstant(end.minusSeconds(60));
      assertThat(entitlements.resolve(renewalOwner).isPremium()).isFalse();
    } else {
      assertThat(renewalOutcome).isNotEqualTo("APPLIED");
      assertThat(statusOf(renewalOwner)).isIn("REFUNDED", "EXPIRED");
      assertThat(entitlements.resolve(renewalOwner).isPremium()).isFalse();
      if (renewalOutcome.equals("RECONCILIATION_REQUIRED")) {
        assertThat(paymentCount(renewalOwner)).isEqualTo(2);
        assertThat(
                jdbc.queryForObject(
                    """
                    select status from subscription_renewal_requests
                    where owner_id = ?
                    """,
                    String.class,
                    renewalOwner))
            .isEqualTo("RECONCILIATION_REQUIRED");
      } else {
        assertThat(paymentCount(renewalOwner)).isEqualTo(1);
      }
    }

    UUID cancelOwner = owner();
    subscriptions.purchase(cancelOwner, "cc-" + cancelOwner, SubscriptionPlan.MONTHLY);
    Instant cancelEnd = occupying(cancelOwner).getExpiresAt();
    clock.setInstant(cancelEnd.minusSeconds(60));
    ExecutorService cancelPool = Executors.newFixedThreadPool(2);
    CountDownLatch cancelStart = new CountDownLatch(1);
    Future<String> cancelled =
        cancelPool.submit(
            () -> run(cancelStart, () -> subscriptions.cancelAutoRenewal(cancelOwner)));
    Future<String> renewed =
        cancelPool.submit(() -> run(cancelStart, () -> subscriptions.renew(cancelOwner)));
    cancelStart.countDown();
    List<String> cancelOutcomes =
        List.of(cancelled.get(10, TimeUnit.SECONDS), renewed.get(10, TimeUnit.SECONDS));
    cancelPool.shutdownNow();
    String cancelOutcome = cancelOutcomes.get(0);
    String renewOutcome = cancelOutcomes.get(1);
    assertThat(cancelOutcome).isIn("APPLIED", "REPLAYED");
    assertThat(renewOutcome).isIn("APPLIED", "IGNORED", "SUBSCRIPTION_CONFLICT");
    assertThat(occupying(cancelOwner).isAutoRenewEnabled()).isFalse();
    if (renewOutcome.equals("APPLIED")) {
      assertThat(occupying(cancelOwner).getExpiresAt()).isAfter(cancelEnd);
    } else {
      assertThat(occupying(cancelOwner).getExpiresAt()).isEqualTo(cancelEnd);
    }
    assertThat(entitlements.resolve(cancelOwner).isPremium()).isTrue();
    assertThat(occupyingCount(cancelOwner)).isEqualTo(1);

    UUID lifetimeOwner = owner();
    subscriptions.purchase(lifetimeOwner, "clt-" + lifetimeOwner, SubscriptionPlan.MONTHLY);
    String monthly = purchaseTransactionId(lifetimeOwner);
    ExecutorService lifePool = Executors.newFixedThreadPool(2);
    CountDownLatch lifeStart = new CountDownLatch(1);
    Future<String> life =
        lifePool.submit(
            () ->
                run(
                    lifeStart,
                    () ->
                        subscriptions.purchase(
                            lifetimeOwner, "clife-" + lifetimeOwner, SubscriptionPlan.LIFETIME)));
    Future<String> monthlyRefund =
        lifePool.submit(
            () -> run(lifeStart, () -> subscriptions.refundFull(lifetimeOwner, monthly)));
    lifeStart.countDown();
    List<String> lifeOutcomes =
        List.of(life.get(10, TimeUnit.SECONDS), monthlyRefund.get(10, TimeUnit.SECONDS));
    lifePool.shutdownNow();
    assertThat(lifeOutcomes.get(0)).isEqualTo("APPLIED");
    assertThat(lifeOutcomes.get(1)).isIn("APPLIED", "IGNORED", "REPLAYED");
    assertThat(occupyingCount(lifetimeOwner)).isEqualTo(1);
    assertThat(entitlements.resolve(lifetimeOwner).isPremium()).isTrue();
    assertThat(entitlements.resolve(lifetimeOwner).plan()).isEqualTo(SubscriptionPlan.LIFETIME);
    assertThat(refundCount(lifetimeOwner)).isEqualTo(1);
  }

  private int paymentCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscription_transactions
            where owner_id = ? and status = 'APPLIED'
              and event_type in ('PURCHASE_SUCCEEDED', 'RENEWAL_SUCCEEDED', 'LIFETIME_ACTIVATED')
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private void assertGapPattern(int periods, List<Integer> refundedIndexes) {
    Periods created = monthlyPeriods(periods);
    for (int index : refundedIndexes) {
      subscriptions.refundFull(created.ownerId(), created.payment(index));
    }
    for (int i = 0; i < periods; i++) {
      boolean expected = !refundedIndexes.contains(i);
      assertPremium(created.ownerId(), midpoint(created.start(i), created.end(i)), expected);
    }
  }

  private String run(CountDownLatch start, ThrowingCall call) throws InterruptedException {
    start.await(5, TimeUnit.SECONDS);
    try {
      return call.execute().outcome().name();
    } catch (BusinessException exception) {
      return exception.errorCode().name();
    }
  }

  private Instant occupyingStart(UUID ownerId) {
    return occupying(ownerId).getStartedAt();
  }

  private Instant occupyingOrEnd(UUID ownerId) {
    SubscriptionEntity occupying =
        transactions.execute(
            status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElse(null));
    return occupying == null ? clock.instant() : occupying.getExpiresAt();
  }

  private String statusOfExpired(UUID ownerId) {
    return jdbc.queryForObject(
        "select status from subscriptions where owner_id = ? and status = 'EXPIRED'",
        String.class,
        ownerId);
  }

  @FunctionalInterface
  private interface ThrowingCall {
    life.awordlater.subscription.model.EventProcessingResult execute();
  }

  private void assertPremium(UUID ownerId, Instant at, boolean expected) {
    clock.setInstant(at);
    assertThat(entitlements.resolve(ownerId).isPremium()).isEqualTo(expected);
  }

  private static Instant midpoint(Instant start, Instant end) {
    return start.plusSeconds((end.getEpochSecond() - start.getEpochSecond()) / 2);
  }

  private UUID owner() {
    return SubscriptionPersistenceSupport.createAccount(transactions, accounts);
  }

  private SubscriptionEntity occupying(UUID ownerId) {
    return transactions.execute(
        status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
  }

  private String purchaseTransactionId(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select provider_transaction_id from subscription_transactions
        where owner_id = ? and event_type = 'PURCHASE_SUCCEEDED' and status = 'APPLIED'
        """,
        String.class,
        ownerId);
  }

  private String renewalTransactionIdStartingAt(UUID ownerId, Instant start) {
    return jdbc.queryForObject(
        """
        select provider_transaction_id from subscription_transactions
        where owner_id = ? and event_type = 'RENEWAL_SUCCEEDED' and status = 'APPLIED'
          and coverage_start_at = ?
        """,
        String.class,
        ownerId,
        java.sql.Timestamp.from(start));
  }

  private String latestRenewalTransactionId(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select provider_transaction_id from subscription_transactions
        where owner_id = ? and event_type = 'RENEWAL_SUCCEEDED' and status = 'APPLIED'
        order by recorded_at desc, id desc
        limit 1
        """,
        String.class,
        ownerId);
  }

  private String unrefundedRenewalTransactionId(UUID ownerId, Instant start, Instant end) {
    return jdbc.queryForObject(
        """
        select payment.provider_transaction_id
        from subscription_transactions payment
        where payment.owner_id = ?
          and payment.status = 'APPLIED'
          and payment.event_type = 'RENEWAL_SUCCEEDED'
          and payment.coverage_start_at = ?
          and payment.coverage_end_at = ?
          and coalesce((
                select sum(refund.amount)
                from subscription_transactions refund
                where refund.original_transaction_id = payment.id
                  and refund.status = 'APPLIED'
                  and refund.event_type in ('REFUND_FULL', 'REFUND_PARTIAL')
              ), 0) < payment.amount
        """,
        String.class,
        ownerId,
        java.sql.Timestamp.from(start),
        java.sql.Timestamp.from(end));
  }

  private String unrefundedRenewalEventId(UUID ownerId, Instant start, Instant end) {
    return jdbc.queryForObject(
        """
        select payment.provider_event_id
        from subscription_transactions payment
        where payment.owner_id = ?
          and payment.status = 'APPLIED'
          and payment.event_type = 'RENEWAL_SUCCEEDED'
          and payment.coverage_start_at = ?
          and payment.coverage_end_at = ?
          and coalesce((
                select sum(refund.amount)
                from subscription_transactions refund
                where refund.original_transaction_id = payment.id
                  and refund.status = 'APPLIED'
                  and refund.event_type in ('REFUND_FULL', 'REFUND_PARTIAL')
              ), 0) < payment.amount
        """,
        String.class,
        ownerId,
        java.sql.Timestamp.from(start),
        java.sql.Timestamp.from(end));
  }

  private String latestRenewalEventId(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select provider_event_id from subscription_transactions
        where owner_id = ? and event_type = 'RENEWAL_SUCCEEDED' and status = 'APPLIED'
        order by recorded_at desc, id desc
        limit 1
        """,
        String.class,
        ownerId);
  }

  private VerifiedPaymentEvent storedRenewal(UUID ownerId, String eventId) {
    return jdbc.queryForObject(
        """
        select provider_event_id, provider_subscription_id, provider_transaction_id,
               occurred_at, coverage_start_at, coverage_end_at, amount, currency, purchased_plan
        from subscription_transactions
        where owner_id = ? and provider_event_id = ?
        """,
        (rs, row) ->
            new VerifiedPaymentEvent(
                SubscriptionProvider.MOCK,
                rs.getString("provider_event_id"),
                rs.getString("provider_subscription_id"),
                rs.getString("provider_transaction_id"),
                null,
                SubscriptionEventType.RENEWAL_SUCCEEDED,
                SubscriptionPlan.valueOf(rs.getString("purchased_plan")),
                rs.getTimestamp("occurred_at").toInstant(),
                rs.getTimestamp("coverage_start_at").toInstant(),
                rs.getTimestamp("coverage_end_at").toInstant(),
                rs.getBigDecimal("amount"),
                rs.getString("currency")),
        ownerId,
        eventId);
  }

  private java.math.BigDecimal refundedAmountFor(UUID ownerId, String originalTransactionId) {
    return jdbc.queryForObject(
        """
        select coalesce(sum(refund.amount), 0)
        from subscription_transactions refund
        join subscription_transactions payment on payment.id = refund.original_transaction_id
        where payment.owner_id = ? and payment.provider_transaction_id = ?
          and refund.status = 'APPLIED'
        """,
        java.math.BigDecimal.class,
        ownerId,
        originalTransactionId);
  }

  private java.math.BigDecimal appliedAmount(UUID ownerId, String transactionId) {
    return jdbc.queryForObject(
        """
        select amount from subscription_transactions
        where owner_id = ? and provider_transaction_id = ? and status = 'APPLIED'
        """,
        java.math.BigDecimal.class,
        ownerId,
        transactionId);
  }

  private String latestLifetimeTransactionId(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select provider_transaction_id from subscription_transactions
        where owner_id = ? and event_type = 'LIFETIME_ACTIVATED' and status = 'APPLIED'
        """,
        String.class,
        ownerId);
  }

  private String statusOf(UUID ownerId) {
    return jdbc.queryForObject(
        "select status from subscriptions where owner_id = ? order by started_at desc limit 1",
        String.class,
        ownerId);
  }

  private String statusOfSuperseded(UUID ownerId) {
    return jdbc.queryForObject(
        "select status from subscriptions where owner_id = ? and status = 'SUPERSEDED'",
        String.class,
        ownerId);
  }

  private int occupyingCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscriptions
            where owner_id = ? and status in ('ACTIVE', 'GRACE_PERIOD')
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private java.math.BigDecimal refundedAmount(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select coalesce(sum(amount), 0) from subscription_transactions
        where owner_id = ? and status = 'APPLIED'
          and event_type in ('REFUND_FULL', 'REFUND_PARTIAL')
        """,
        java.math.BigDecimal.class,
        ownerId);
  }

  private int refundCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscription_transactions
            where owner_id = ? and status = 'APPLIED'
              and event_type in ('REFUND_FULL', 'REFUND_PARTIAL')
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private record Periods(
      UUID ownerId, List<Instant> starts, List<Instant> ends, List<String> payments) {
    Instant start(int index) {
      return starts.get(index);
    }

    Instant end(int index) {
      return ends.get(index);
    }

    String payment(int index) {
      return payments.get(index);
    }
  }
}
