package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.entity.SubscriptionPurchaseRequestEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.PurchaseClaimResult;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.SubscriptionPlan;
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
class SubscriptionFinancialConsistencyIT {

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
  void refundingAnEarlyFutureRenewalKeepsTheCurrentPaidPeriod() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "early-ref-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant originalEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(originalEnd.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    String renewal = latestRenewalTransactionId(ownerId);
    subscriptions.refundFull(ownerId, renewal);

    clock.setInstant(originalEnd.minusSeconds(1));
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(occupying(ownerId).getExpiresAt()).isEqualTo(originalEnd);
    clock.setInstant(originalEnd);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    assertThat(refundStatus(ownerId, renewal)).isEqualTo("APPLIED");
  }

  @Test
  void currentPeriodFullRefundRemovesAccessAndPartialFutureRefundDoesNot() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "cur-" + ownerId, SubscriptionPlan.MONTHLY);
    String purchase = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    subscriptions.refundFull(ownerId, purchase);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();

    UUID futureOwner = owner();
    subscriptions.purchase(futureOwner, "fut-" + futureOwner, SubscriptionPlan.MONTHLY);
    Instant end = occupying(futureOwner).getExpiresAt();
    clock.setInstant(end.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(futureOwner);
    String renewal = latestRenewalTransactionId(futureOwner);
    subscriptions.refundPartial(futureOwner, renewal, "part-fut", "4.0000");
    assertThat(entitlements.resolve(futureOwner).isPremium()).isTrue();
    subscriptions.refundPartial(futureOwner, renewal, "part-fut-2", "5.9900");
    clock.setInstant(end.minusSeconds(1));
    assertThat(entitlements.resolve(futureOwner).isPremium()).isTrue();
    assertThat(occupying(futureOwner).getExpiresAt()).isEqualTo(end);
  }

  @Test
  void refundingTheCurrentPeriodKeepsALaterPaidPeriodUnavailableUntilItStarts() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "gap-" + ownerId, SubscriptionPlan.MONTHLY);
    String purchase = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    Instant end = occupying(ownerId).getExpiresAt();
    clock.setInstant(end.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    subscriptions.refundFull(ownerId, purchase);

    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    clock.setInstant(end);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(occupying(ownerId).getStartedAt()).isEqualTo(end);
  }

  @Test
  void disconnectedPaidPeriodsDoNotGrantAccessDuringTheUnpaidGap() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "disc-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    subscriptions.renew(ownerId);
    Instant secondEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(secondEnd);
    subscriptions.renew(ownerId);
    String middle = renewalTransactionIdStartingAt(ownerId, firstEnd);
    clock.setInstant(firstEnd.minusSeconds(1));
    subscriptions.refundFull(ownerId, middle);

    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    clock.setInstant(firstEnd);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    clock.setInstant(secondEnd);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void cancellingAutoRenewalKeepsAConfirmedPaidPlanTransition() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "paid-" + ownerId, SubscriptionPlan.MONTHLY);
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY);
    Instant boundary = occupying(ownerId).getExpiresAt();
    clock.setInstant(boundary.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    Instant yearlyEnd = occupying(ownerId).getExpiresAt();
    subscriptions.cancelAutoRenewal(ownerId);

    assertThat(occupying(ownerId).isAutoRenewEnabled()).isFalse();
    assertThat(occupying(ownerId).getPendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);
    assertThat(occupying(ownerId).isPendingPlanConfirmed()).isTrue();
    assertThat(occupying(ownerId).getGracePeriodUntil()).isNull();
    clock.setInstant(boundary);
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.YEARLY);
    assertThat(occupying(ownerId).getExpiresAt()).isEqualTo(yearlyEnd);
    subscriptions.cancelAutoRenewal(ownerId);
    assertThat(occupying(ownerId).getPendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);
  }

  @Test
  void cancellingAutoRenewalStillClearsAnUnpaidScheduledPlanChange() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "unpaid-" + ownerId, SubscriptionPlan.MONTHLY);
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY);
    subscriptions.cancelAutoRenewal(ownerId);
    assertThat(occupying(ownerId).getPendingPlan()).isNull();
    assertThat(occupying(ownerId).isAutoRenewEnabled()).isFalse();
    subscriptions.restoreAutoRenewal(ownerId);
    assertThat(occupying(ownerId).isAutoRenewEnabled()).isTrue();
  }

  @Test
  void refundAndCancellationPreservePaidCoverageIndependently() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "cr-" + ownerId, SubscriptionPlan.MONTHLY);
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY);
    Instant boundary = occupying(ownerId).getExpiresAt();
    clock.setInstant(boundary.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    String renewal = latestRenewalTransactionId(ownerId);
    subscriptions.cancelAutoRenewal(ownerId);
    subscriptions.refundFull(ownerId, renewal);
    assertThat(occupying(ownerId).getExpiresAt()).isEqualTo(boundary);
    assertThat(occupying(ownerId).getPendingPlan()).isNull();
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();

    UUID other = owner();
    subscriptions.purchase(other, "rc-" + other, SubscriptionPlan.MONTHLY);
    subscriptions.schedulePlanChange(other, SubscriptionPlan.YEARLY);
    Instant otherBoundary = occupying(other).getExpiresAt();
    clock.setInstant(otherBoundary.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(other);
    String otherRenewal = latestRenewalTransactionId(other);
    subscriptions.refundFull(other, otherRenewal);
    subscriptions.cancelAutoRenewal(other);
    assertThat(occupying(other).getExpiresAt()).isEqualTo(otherBoundary);
    assertThat(entitlements.resolve(other).isPremium()).isTrue();
  }

  @Test
  void failedRetryCannotBypassAnotherAccountsBlockingReservation() {
    UUID ownerId = owner();
    subscriptions.failPurchase(ownerId, "failed-a-" + ownerId, SubscriptionPlan.MONTHLY);
    purchaseRequests.reserve(
        new PurchaseRequest(ownerId, "active-b-" + ownerId, SubscriptionPlan.MONTHLY));
    int invocations = mockPayments.purchaseInvocations();
    assertThatThrownBy(
            () -> subscriptions.purchase(ownerId, "failed-a-" + ownerId, SubscriptionPlan.MONTHLY))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
    assertThat(mockPayments.purchaseInvocations()).isEqualTo(invocations);
    assertThat(requestStatus(ownerId, "failed-a-" + ownerId)).isEqualTo("FAILED");
    assertThat(requestStatus(ownerId, "active-b-" + ownerId)).isEqualTo("ACCEPTED");
  }

  @Test
  void staleWorkerCannotClaimOrChargeAfterReservationReplacement() {
    UUID ownerId = owner();
    SubscriptionPurchaseRequestEntity first =
        purchaseRequests.reserve(
            new PurchaseRequest(ownerId, "stale-a-" + ownerId, SubscriptionPlan.MONTHLY));
    UUID staleAttempt = first.getAttemptId();
    clock.setInstant(first.getReservedUntil());
    purchaseRequests.reserve(
        new PurchaseRequest(ownerId, "stale-b-" + ownerId, SubscriptionPlan.MONTHLY));
    int invocations = mockPayments.purchaseInvocations();
    assertThat(purchaseRequests.claim(ownerId, "stale-a-" + ownerId, staleAttempt))
        .isEqualTo(PurchaseClaimResult.REJECTED);
    assertThat(mockPayments.purchaseInvocations()).isEqualTo(invocations);
    assertThat(requestStatus(ownerId, "stale-a-" + ownerId)).isEqualTo("FAILED");
  }

  @Test
  void claimAtExactReservationExpirationIsRejected() {
    UUID ownerId = owner();
    SubscriptionPurchaseRequestEntity stored =
        purchaseRequests.reserve(
            new PurchaseRequest(ownerId, "exp-" + ownerId, SubscriptionPlan.MONTHLY));
    clock.setInstant(stored.getReservedUntil());
    int invocations = mockPayments.purchaseInvocations();
    assertThat(purchaseRequests.claim(ownerId, "exp-" + ownerId, stored.getAttemptId()))
        .isEqualTo(PurchaseClaimResult.REJECTED);
    assertThat(mockPayments.purchaseInvocations()).isEqualTo(invocations);
  }

  @Test
  void refundAndRevokeUseOperationTimeAndReplayKeepsTheOriginalTimestamp() {
    UUID ownerId = owner();
    Instant purchasedAt = clock.instant();
    subscriptions.purchase(ownerId, "ts-" + ownerId, SubscriptionPlan.MONTHLY);
    String purchase = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    clock.setInstant(Instant.parse("2026-01-20T12:00:00Z"));
    subscriptions.refundPartial(ownerId, purchase, "ts-part", "1.0000");
    Instant refundAt = refundOccurredAt(ownerId, "REFUND_PARTIAL");
    assertThat(refundAt).isEqualTo(Instant.parse("2026-01-20T12:00:00Z"));
    assertThat(refundAt).isNotEqualTo(purchasedAt);
    clock.setInstant(Instant.parse("2026-01-25T12:00:00Z"));
    var replay = subscriptions.refundPartial(ownerId, purchase, "ts-part", "1.0000");
    assertThat(replay.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(refundOccurredAt(ownerId, "REFUND_PARTIAL")).isEqualTo(refundAt);

    UUID revokeOwner = owner();
    subscriptions.purchase(revokeOwner, "rv-" + revokeOwner, SubscriptionPlan.MONTHLY);
    clock.setInstant(Instant.parse("2026-01-20T08:00:00Z"));
    subscriptions.revoke(revokeOwner);
    Instant revokedAt = refundOccurredAt(revokeOwner, "REVOKED");
    assertThat(revokedAt).isEqualTo(Instant.parse("2026-01-20T08:00:00Z"));
    clock.setInstant(Instant.parse("2026-01-28T08:00:00Z"));
    subscriptions.revoke(revokeOwner);
    assertThat(refundOccurredAt(revokeOwner, "REVOKED")).isEqualTo(revokedAt);
  }

  @Test
  void lifetimeRefundAndOverRefundAndWrongOriginalStayRejectedOrRestored() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "life-ts-" + ownerId, SubscriptionPlan.LIFETIME);
    String lifetime = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    clock.setInstant(Instant.parse("2026-01-18T12:00:00Z"));
    subscriptions.refundFull(ownerId, lifetime);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    assertThat(refundOccurredAt(ownerId, "REFUND_FULL"))
        .isEqualTo(Instant.parse("2026-01-18T12:00:00Z"));

    UUID monthly = owner();
    subscriptions.purchase(monthly, "over-" + monthly, SubscriptionPlan.MONTHLY);
    String txn = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, monthly);
    assertThatThrownBy(() -> subscriptions.refundPartial(monthly, txn, "over", "10.0000"))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.INVALID_REFUND);
    assertThat(subscriptions.refundFull(monthly, "missing-txn").outcome())
        .isEqualTo(EventProcessingOutcome.UNRESOLVED);
  }

  @Test
  void conflictingFinancialCoverageLeavesStateUnchanged() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "eq-" + ownerId, SubscriptionPlan.MONTHLY);
    var original =
        SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, ownerId, "eq-" + ownerId);
    var conflict =
        new life.awordlater.subscription.model.VerifiedPaymentEvent(
            original.provider(),
            "eq-conflict-" + ownerId,
            original.providerSubscriptionId(),
            original.providerTransactionId(),
            null,
            original.eventType(),
            original.plan(),
            original.occurredAt(),
            original.periodStart().plusSeconds(1),
            original.periodEnd(),
            original.amount(),
            original.currency());
    assertThatThrownBy(() -> subscriptions.apply(ownerId, conflict))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(appliedChargeCount(ownerId)).isEqualTo(1);
  }

  private UUID owner() {
    return SubscriptionPersistenceSupport.createAccount(transactions, accounts);
  }

  private SubscriptionEntity occupying(UUID ownerId) {
    return transactions.execute(
        status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
  }

  private String latestRenewalTransactionId(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select provider_transaction_id from subscription_transactions
        where owner_id = ? and status = 'APPLIED' and event_type = 'RENEWAL_SUCCEEDED'
        order by recorded_at desc, id desc
        limit 1
        """,
        String.class,
        ownerId);
  }

  private String renewalTransactionIdStartingAt(UUID ownerId, Instant start) {
    return jdbc.queryForObject(
        """
        select provider_transaction_id from subscription_transactions
        where owner_id = ? and status = 'APPLIED' and event_type = 'RENEWAL_SUCCEEDED'
          and coverage_start_at = ?
        """,
        String.class,
        ownerId,
        java.sql.Timestamp.from(start));
  }

  private String requestStatus(UUID ownerId, String requestId) {
    return jdbc.queryForObject(
        """
        select status from subscription_purchase_requests
        where owner_id = ? and request_id = ?
        """,
        String.class,
        ownerId,
        requestId);
  }

  private String refundStatus(UUID ownerId, String originalTransactionId) {
    return jdbc.queryForObject(
        """
        select status from subscription_transactions
        where owner_id = ? and original_provider_transaction_id = ?
          and event_type = 'REFUND_FULL'
        """,
        String.class,
        ownerId,
        originalTransactionId);
  }

  private Instant refundOccurredAt(UUID ownerId, String eventType) {
    return jdbc.queryForObject(
        """
        select occurred_at from subscription_transactions
        where owner_id = ? and event_type = ? and status = 'APPLIED'
        """,
        (rs, row) -> rs.getTimestamp("occurred_at").toInstant(),
        ownerId,
        eventType);
  }

  private int appliedChargeCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscription_transactions
            where owner_id = ? and status = 'APPLIED'
              and event_type in ('PURCHASE_SUCCEEDED', 'LIFETIME_ACTIVATED', 'RENEWAL_SUCCEEDED')
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }
}
