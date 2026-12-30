package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import life.awordlater.subscription.provider.MockPaymentProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionService;
import life.awordlater.usage.SqlStatementCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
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
@Import({
  MutableClockConfiguration.class,
  SubscriptionLifecycleHardeningIT.SqlCaptureConfiguration.class
})
class SubscriptionLifecycleHardeningIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionService subscriptions;

  @Autowired
  life.awordlater.subscription.service.SubscriptionPurchaseRequestService purchaseRequests;

  @Autowired SubscriptionRepository subscriptionRows;
  @Autowired EntitlementService entitlements;
  @Autowired MockPaymentProvider mockPayments;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;
  @Autowired MutableClockConfiguration.MutableClock clock;

  @BeforeEach
  void resetClock() {
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
  }

  @Test
  void ineligiblePurchasesDoNotChargeTheProvider() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "life-" + ownerId, SubscriptionPlan.LIFETIME);
    int charges = mockPayments.chargeCount();

    assertRejected(ownerId, "m-" + ownerId, SubscriptionPlan.MONTHLY, charges);
    assertRejected(ownerId, "y-" + ownerId, SubscriptionPlan.YEARLY, charges);
    assertRejected(ownerId, "l2-" + ownerId, SubscriptionPlan.LIFETIME, charges);
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
    assertThat(chargedBlockingCount(ownerId)).isZero();
  }

  @Test
  void occupyingMonthlyRejectsDuplicateAndDirectYearlyPurchases() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "m-" + ownerId, SubscriptionPlan.MONTHLY);
    int charges = mockPayments.chargeCount();
    assertRejected(ownerId, "m2-" + ownerId, SubscriptionPlan.MONTHLY, charges);
    assertRejected(ownerId, "y-" + ownerId, SubscriptionPlan.YEARLY, charges);
    var upgrade = subscriptions.purchase(ownerId, "life-" + ownerId, SubscriptionPlan.LIFETIME);
    assertThat(upgrade.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(mockPayments.chargeCount()).isEqualTo(charges + 1);
  }

  @Test
  void twoAccountsMayReuseTheSameRequestId() {
    UUID first = owner();
    UUID second = owner();
    subscriptions.purchase(first, "12345", SubscriptionPlan.MONTHLY);
    subscriptions.purchase(second, "12345", SubscriptionPlan.YEARLY);

    var firstEvent = SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, first, "12345");
    var secondEvent = SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, second, "12345");
    assertThat(firstEvent.providerEventId()).isNotEqualTo(secondEvent.providerEventId());
    assertThat(firstEvent.providerSubscriptionId())
        .isNotEqualTo(secondEvent.providerSubscriptionId());
    assertThat(firstEvent.providerTransactionId())
        .isNotEqualTo(secondEvent.providerTransactionId());
    assertThat(entitlements.resolve(first).plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(entitlements.resolve(second).plan()).isEqualTo(SubscriptionPlan.YEARLY);
  }

  @Test
  void completedPurchaseReplaysWithoutASecondCharge() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "same-" + ownerId, SubscriptionPlan.MONTHLY);
    int charges = mockPayments.chargeCount();
    var replay = subscriptions.purchase(ownerId, "same-" + ownerId, SubscriptionPlan.MONTHLY);
    assertThat(replay.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(mockPayments.chargeCount()).isEqualTo(charges);
    assertThatThrownBy(
            () -> subscriptions.purchase(ownerId, "same-" + ownerId, SubscriptionPlan.YEARLY))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    assertThat(mockPayments.chargeCount()).isEqualTo(charges);
  }

  @Test
  void providerCallInsideAnActiveTransactionIsRejectedBeforeCharging() {
    UUID ownerId = owner();
    int charges = mockPayments.chargeCount();
    assertThatThrownBy(
            () ->
                transactions.execute(
                    status ->
                        subscriptions.purchase(ownerId, "tx-" + ownerId, SubscriptionPlan.MONTHLY)))
        .isInstanceOf(IllegalStateException.class);
    assertThat(mockPayments.chargeCount()).isEqualTo(charges);
  }

  @Test
  void earlyMonthlyRenewalKeepsPremiumAccessContinuous() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "early-" + ownerId, SubscriptionPlan.MONTHLY);
    SubscriptionEntity occupying = occupying(ownerId);
    Instant startedAt = occupying.getStartedAt();
    Instant expires = occupying.getExpiresAt();
    Instant early = expires.minusSeconds(2 * 24 * 60 * 60);
    clock.setInstant(early);
    subscriptions.renew(ownerId);

    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    clock.setInstant(expires.minusNanos(1_000));
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    clock.setInstant(expires);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(occupying(ownerId).getStartedAt()).isEqualTo(startedAt);
    assertThat(occupying(ownerId).getExpiresAt()).isAfter(expires);
  }

  @Test
  void earlyScheduledPlanChangeDoesNotSwitchProductBeforeTheBoundary() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "plan-" + ownerId, SubscriptionPlan.MONTHLY);
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY);
    Instant expires = occupying(ownerId).getExpiresAt();
    clock.setInstant(expires.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);

    clock.setInstant(expires.minusNanos(1_000));
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    clock.setInstant(expires);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.YEARLY);
  }

  @Test
  void cumulativePartialRefundsThatReachTheOriginalAmountRevokeAccess() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "cum-" + ownerId, SubscriptionPlan.MONTHLY);
    String txn = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    subscriptions.refundPartial(ownerId, txn, "cum-a", "4.0000");
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    subscriptions.refundPartial(ownerId, txn, "cum-b", "5.9900");
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    assertThat(occupyingCount(ownerId)).isZero();
    assertThat(refundedAmount(ownerId)).isEqualByComparingTo("9.9900");
  }

  @Test
  void fullRefundPreservesOriginalCurrencyAndRejectsMismatchedCurrency() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "eur-" + ownerId, SubscriptionPlan.MONTHLY);
    String txn = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    jdbc.update(
        "update subscription_transactions set currency = 'EUR' where owner_id = ? and provider_transaction_id = ?",
        ownerId,
        txn);

    assertThatThrownBy(
            () ->
                subscriptions.apply(
                    ownerId,
                    new VerifiedPaymentEvent(
                        SubscriptionProvider.MOCK,
                        "refund-mismatch-" + ownerId,
                        occupying(ownerId).getProviderSubscriptionId(),
                        "refund-txn-" + ownerId,
                        txn,
                        SubscriptionEventType.REFUND_FULL,
                        null,
                        clock.instant(),
                        null,
                        null,
                        new BigDecimal("9.9900"),
                        "USD")))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.INVALID_REFUND);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void expiredCancellationDoesNotWriteSubscriptionOrHistory() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "can-" + ownerId, SubscriptionPlan.MONTHLY);
    clock.setInstant(occupying(ownerId).getExpiresAt());
    SqlStatementCapture capture = (SqlStatementCapture) dataSource;
    capture.clear();
    assertThatThrownBy(() -> subscriptions.cancelAutoRenewal(ownerId))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
    long updates =
        capture.statements().stream()
            .map(SqlStatementCapture::normalize)
            .filter(statement -> statement.startsWith("update subscriptions"))
            .count();
    long inserts =
        capture.statements().stream()
            .map(SqlStatementCapture::normalize)
            .filter(statement -> statement.startsWith("insert into subscription_transactions"))
            .count();
    assertThat(updates).isZero();
    assertThat(inserts).isZero();
    assertThat(occupying(ownerId).getStatus().name()).isEqualTo("ACTIVE");
  }

  @Test
  void chargedRequestRecoveryDoesNotChargeAgain() {
    UUID ownerId = owner();
    failHistoryInserts();
    assertThatThrownBy(
            () -> subscriptions.purchase(ownerId, "rec-" + ownerId, SubscriptionPlan.MONTHLY))
        .isInstanceOf(RuntimeException.class);
    int charges = mockPayments.chargeCount();
    dropHistoryTrigger();
    var recovered = subscriptions.recoverPurchase(ownerId, "rec-" + ownerId);
    assertThat(recovered.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(mockPayments.chargeCount()).isEqualTo(charges);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void duplicateFinancialChargeWithADifferentEventIdIsIgnored() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "dup-" + ownerId, SubscriptionPlan.MONTHLY);
    var original =
        SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, ownerId, "dup-" + ownerId);
    var duplicate =
        new VerifiedPaymentEvent(
            original.provider(),
            "other-event-" + ownerId,
            original.providerSubscriptionId(),
            original.providerTransactionId(),
            null,
            original.eventType(),
            original.plan(),
            original.occurredAt(),
            original.periodStart(),
            original.periodEnd(),
            original.amount(),
            original.currency());
    var result = subscriptions.apply(ownerId, duplicate);
    assertThat(result.outcome()).isEqualTo(EventProcessingOutcome.IGNORED);
    assertThat(appliedChargeCount(ownerId)).isEqualTo(1);
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
  }

  private void assertRejected(UUID ownerId, String requestId, SubscriptionPlan plan, int charges) {
    assertThatThrownBy(() -> subscriptions.purchase(ownerId, requestId, plan))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
    assertThat(mockPayments.chargeCount()).isEqualTo(charges);
    assertThat(chargedBlockingCount(ownerId)).isZero();
  }

  @Test
  void occupyingYearlyRejectsDuplicateAndDirectMonthlyPurchases() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "y-" + ownerId, SubscriptionPlan.YEARLY);
    int charges = mockPayments.chargeCount();
    assertRejected(ownerId, "y2-" + ownerId, SubscriptionPlan.YEARLY, charges);
    assertRejected(ownerId, "m-" + ownerId, SubscriptionPlan.MONTHLY, charges);
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
  }

  @Test
  void maximumLengthRequestIdRemainsValidAndBounded() {
    UUID ownerId = owner();
    String requestId = "r".repeat(128);
    subscriptions.purchase(ownerId, requestId, SubscriptionPlan.MONTHLY);
    var event = SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, ownerId, requestId);
    assertThat(event.providerEventId()).hasSizeLessThanOrEqualTo(128);
    assertThat(event.providerSubscriptionId()).hasSizeLessThanOrEqualTo(128);
    assertThat(event.providerTransactionId()).hasSizeLessThanOrEqualTo(128);
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.MONTHLY);
  }

  @Test
  void fullRefundDerivesOriginalCurrencyAndRemainingAmount() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "der-" + ownerId, SubscriptionPlan.MONTHLY);
    String txn = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    subscriptions.refundPartial(ownerId, txn, "der-partial", "1.0000");
    jdbc.update(
        "update subscription_transactions set currency = 'EUR' where owner_id = ? and provider_transaction_id = ?",
        ownerId,
        txn);
    var refunded = subscriptions.refundFull(ownerId, txn);
    assertThat(refunded.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(refundedAmount(ownerId)).isEqualByComparingTo("9.9900");
    assertThat(
            jdbc.queryForObject(
                """
                select currency from subscription_transactions
                where owner_id = ? and event_type = 'REFUND_FULL' and status = 'APPLIED'
                """,
                String.class,
                ownerId))
        .isEqualTo("EUR");
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
  }

  @Test
  void invalidRefundAmountsAreRejectedWithoutChangingAccess() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "amt-" + ownerId, SubscriptionPlan.MONTHLY);
    String txn = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    assertThatThrownBy(() -> subscriptions.refundPartial(ownerId, txn, "zero", "0.0000"))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.INVALID_REFUND);
    assertThatThrownBy(() -> subscriptions.refundPartial(ownerId, txn, "neg", "-1.0000"))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(() -> subscriptions.refundPartial(ownerId, txn, "over", "10.0000"))
        .isInstanceOf(BusinessException.class);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(refundedAmount(ownerId)).isEqualByComparingTo("0");
  }

  @Test
  void unknownOriginalPaymentStaysUnresolved() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "unk-" + ownerId, SubscriptionPlan.MONTHLY);
    var result = subscriptions.refundFull(ownerId, "missing-txn-" + ownerId);
    assertThat(result.outcome()).isEqualTo(EventProcessingOutcome.UNRESOLVED);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void anotherAccountCannotRefundAForeignPayment() {
    UUID ownerId = owner();
    UUID other = owner();
    subscriptions.purchase(ownerId, "own-" + ownerId, SubscriptionPlan.MONTHLY);
    subscriptions.purchase(other, "oth-" + other, SubscriptionPlan.MONTHLY);
    String foreign = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    assertThatThrownBy(() -> subscriptions.refundFull(other, foreign))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_NOT_FOUND);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(entitlements.resolve(other).isPremium()).isTrue();
  }

  @Test
  void historicalPaymentRefundDoesNotRevokeANewerPaidPeriod() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "hist-" + ownerId, SubscriptionPlan.MONTHLY);
    String original = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    Instant expires = occupying(ownerId).getExpiresAt();
    clock.setInstant(expires);
    subscriptions.renew(ownerId);
    subscriptions.refundFull(ownerId, original);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
  }

  @Test
  void lifetimeCumulativeRefundRestoresTheEligibleRecurringGrant() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "lr-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant monthlyEnd = occupying(ownerId).getExpiresAt();
    subscriptions.purchase(ownerId, "ll-" + ownerId, SubscriptionPlan.LIFETIME);
    String lifetimeTxn = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    subscriptions.refundPartial(ownerId, lifetimeTxn, "ll-a", "100.0000");
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.LIFETIME);
    subscriptions.refundPartial(ownerId, lifetimeTxn, "ll-b", "99.9900");
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(occupying(ownerId).getExpiresAt()).isEqualTo(monthlyEnd);
    assertThat(occupying(ownerId).isAutoRenewEnabled()).isFalse();
  }

  @Test
  void failedPurchaseCannotOverwriteACompletedOrChargedRequest() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "fp-" + ownerId, SubscriptionPlan.MONTHLY);
    int charges = mockPayments.chargeCount();
    assertThatThrownBy(
            () -> subscriptions.failPurchase(ownerId, "fp-" + ownerId, SubscriptionPlan.MONTHLY))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(mockPayments.chargeCount()).isEqualTo(charges);
  }

  @Test
  void unclaimedExpiredReservationDoesNotBlockALaterPurchase() {
    UUID ownerId = owner();
    purchaseRequests.reserve(
        new life.awordlater.subscription.model.PurchaseRequest(
            ownerId, "old-" + ownerId, SubscriptionPlan.MONTHLY));
    clock.setInstant(clock.instant().plusSeconds(16 * 60));
    var purchased = subscriptions.purchase(ownerId, "new-" + ownerId, SubscriptionPlan.MONTHLY);
    assertThat(purchased.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void conflictingFinancialChargeWithADifferentEventIdIsRejected() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "cf-" + ownerId, SubscriptionPlan.MONTHLY);
    var original =
        SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, ownerId, "cf-" + ownerId);
    var conflict =
        new VerifiedPaymentEvent(
            original.provider(),
            "conflict-event-" + ownerId,
            original.providerSubscriptionId(),
            original.providerTransactionId(),
            null,
            original.eventType(),
            original.plan(),
            original.occurredAt(),
            original.periodStart(),
            original.periodEnd(),
            original.amount().add(new BigDecimal("1.0000")),
            original.currency());
    assertThatThrownBy(() -> subscriptions.apply(ownerId, conflict))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    assertThat(appliedChargeCount(ownerId)).isEqualTo(1);
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
  }

  @Test
  void yearlyRenewalProductMismatchIsRejected() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "pm-" + ownerId, SubscriptionPlan.MONTHLY);
    SubscriptionEntity occupying = occupying(ownerId);
    Instant start = occupying.getExpiresAt();
    Instant end = start.plusSeconds(365L * 24 * 60 * 60);
    assertThatThrownBy(
            () ->
                subscriptions.apply(
                    ownerId,
                    new VerifiedPaymentEvent(
                        SubscriptionProvider.MOCK,
                        "bad-renew-" + ownerId,
                        occupying.getProviderSubscriptionId(),
                        "bad-renew-txn-" + ownerId,
                        null,
                        SubscriptionEventType.RENEWAL_SUCCEEDED,
                        SubscriptionPlan.YEARLY,
                        start,
                        start,
                        end,
                        new BigDecimal("79.9900"),
                        "USD")))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    assertThat(occupying(ownerId).getPlan()).isEqualTo(SubscriptionPlan.MONTHLY);
  }

  private UUID owner() {
    return SubscriptionPersistenceSupport.createAccount(transactions, accounts);
  }

  private SubscriptionEntity occupying(UUID ownerId) {
    return transactions.execute(
        status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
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

  private int chargedBlockingCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscription_purchase_requests
            where owner_id = ? and status in ('ACCEPTED', 'CHARGED', 'RECONCILIATION_REQUIRED')
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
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

  private BigDecimal refundedAmount(UUID ownerId) {
    BigDecimal amount =
        jdbc.queryForObject(
            """
            select coalesce(sum(amount), 0) from subscription_transactions
            where owner_id = ? and status = 'APPLIED'
              and event_type in ('REFUND_FULL', 'REFUND_PARTIAL')
            """,
            BigDecimal.class,
            ownerId);
    return amount == null ? BigDecimal.ZERO : amount;
  }

  private void failHistoryInserts() {
    jdbc.execute(
        """
        create function awordlater_fail_subscription_history() returns trigger language plpgsql as $$
        begin
          raise exception 'forced history failure' using errcode = 'P0001';
        end;
        $$
        """);
    jdbc.execute(
        """
        create trigger awordlater_fail_subscription_history
        before insert on subscription_transactions
        for each row execute function awordlater_fail_subscription_history()
        """);
  }

  private void dropHistoryTrigger() {
    jdbc.execute(
        "drop trigger if exists awordlater_fail_subscription_history on subscription_transactions");
    jdbc.execute("drop function if exists awordlater_fail_subscription_history()");
  }

  @TestConfiguration
  static class SqlCaptureConfiguration {
    @Bean
    static BeanPostProcessor sqlCapture() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (bean instanceof DataSource captured && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(captured);
          }
          return bean;
        }
      };
    }
  }
}
