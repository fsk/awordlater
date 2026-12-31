package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.EventProcessingResult;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.provider.MockPaymentProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.service.EntitlementService;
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
class SubscriptionLifecycleConcurrencyIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionService subscriptions;
  @Autowired SubscriptionRepository subscriptionRows;
  @Autowired EntitlementService entitlements;
  @Autowired MockPaymentProvider mockPayments;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired MutableClockConfiguration.MutableClock clock;

  @Autowired
  life.awordlater.subscription.service.SubscriptionPurchaseRequestService purchaseRequests;

  @BeforeEach
  void resetClock() {
    clock.setInstant(java.time.Instant.parse("2026-01-15T12:00:00Z"));
  }

  @Test
  void eightConcurrentIdenticalPurchasesChargeOnce() throws Exception {
    UUID ownerId = owner();
    int before = mockPayments.chargeCount();
    Outcome outcome =
        run(8, () -> subscriptions.purchase(ownerId, "same-" + ownerId, SubscriptionPlan.MONTHLY));
    assertThat(outcome.applied).isEqualTo(1);
    assertThat(outcome.replayed).isEqualTo(7);
    assertThat(outcome.conflicts).isZero();
    assertThat(outcome.unexpected).isEmpty();
    assertThat(mockPayments.chargeCount()).isEqualTo(before + 1);
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
    assertThat(historyCount(ownerId)).isEqualTo(1);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void eightConcurrentIdenticalProviderEventsApplyOnce() throws Exception {
    UUID ownerId = owner();
    var purchased = subscriptions.purchase(ownerId, "evt-" + ownerId, SubscriptionPlan.MONTHLY);
    var event =
        SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, ownerId, "evt-" + ownerId);
    Outcome outcome = run(8, () -> subscriptions.apply(ownerId, mockPayments.replay(event)));
    assertThat(outcome.replayed).isEqualTo(8);
    assertThat(outcome.unexpected).isEmpty();
    assertThat(historyCount(ownerId)).isEqualTo(1);
    assertThat(purchased.subscriptionId()).isNotNull();
  }

  @Test
  void conflictingDuplicateProviderEventIsRejected() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "cf-" + ownerId, SubscriptionPlan.MONTHLY);
    var original =
        SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, ownerId, "cf-" + ownerId);
    var conflict = mockPayments.conflict(original);
    Outcome outcome =
        run(
            8,
            () -> {
              try {
                return subscriptions.apply(ownerId, conflict);
              } catch (BusinessException exception) {
                if (exception.errorCode() == ErrorCode.EVENT_PAYLOAD_CONFLICT) {
                  return new EventProcessingResult(
                      EventProcessingOutcome.CONFLICT, null, conflict.providerEventId());
                }
                throw exception;
              }
            });
    assertThat(outcome.conflicts).isEqualTo(8);
    assertThat(historyCount(ownerId)).isEqualTo(1);
  }

  @Test
  void concurrentDifferentPurchasesForTheSameAccountLeaveOneGrant() throws Exception {
    UUID ownerId = owner();
    Outcome outcome =
        run(
            2,
            index ->
                () ->
                    subscriptions.purchase(
                        ownerId,
                        "diff-" + index + "-" + ownerId,
                        index == 0 ? SubscriptionPlan.MONTHLY : SubscriptionPlan.YEARLY));
    assertThat(outcome.applied).isEqualTo(1);
    assertThat(outcome.conflicts).isEqualTo(1);
    assertThat(outcome.unexpected).isEmpty();
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
  }

  @Test
  void concurrentPurchasesForDifferentAccountsBothSucceed() throws Exception {
    UUID first = owner();
    UUID second = owner();
    Outcome outcome =
        run(
            2,
            index ->
                () ->
                    subscriptions.purchase(
                        index == 0 ? first : second, "acct-" + index, SubscriptionPlan.MONTHLY));
    assertThat(outcome.applied).isEqualTo(2);
    assertThat(occupyingCount(first)).isEqualTo(1);
    assertThat(occupyingCount(second)).isEqualTo(1);
  }

  @Test
  void concurrentPartialRefundsCannotExceedOriginalAmount() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "pr-" + ownerId, SubscriptionPlan.MONTHLY);
    Outcome outcome =
        run(
            2,
            index ->
                () ->
                    subscriptions.refundPartial(
                        ownerId,
                        SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId),
                        "pr-" + index,
                        "6.0000"));
    assertThat(outcome.applied).isEqualTo(1);
    assertThat(outcome.conflicts).isEqualTo(1);
    assertThat(refundedAmount(ownerId)).isEqualByComparingTo("6.0000");
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void concurrentDuplicateLifetimeRefundsRestoreOnce() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "yr-" + ownerId, SubscriptionPlan.YEARLY);
    UUID yearlyId =
        transactions.execute(
            status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow().getId());
    subscriptions.purchase(ownerId, "lt-" + ownerId, SubscriptionPlan.LIFETIME);
    Outcome outcome =
        run(
            8,
            () ->
                subscriptions.refundFull(
                    ownerId,
                    SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId)));
    assertThat(outcome.applied).isEqualTo(1);
    assertThat(outcome.replayed).isEqualTo(7);
    assertThat(outcome.unexpected).isEmpty();
    UUID restoredId =
        transactions.execute(
            status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow().getId());
    assertThat(restoredId).isEqualTo(yearlyId);
  }

  @Test
  void concurrentIdenticalRenewalEventsAdvanceThePeriodOnce() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "rn-" + ownerId, SubscriptionPlan.MONTHLY);
    var occupying =
        transactions.execute(
            status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
    clock.setInstant(occupying.getExpiresAt());
    var event =
        mockPayments.renew(
            occupying.getProviderSubscriptionId(),
            occupying.getPlan(),
            occupying.getExpiresAt(),
            occupying.getExpiresAt().atZone(java.time.ZoneOffset.UTC).plusMonths(1).toInstant(),
            "attempt-0");
    Outcome outcome = run(8, () -> subscriptions.apply(ownerId, event));
    assertThat(outcome.applied).isEqualTo(1);
    assertThat(outcome.replayed).isEqualTo(7);
    assertThat(outcome.unexpected).isEmpty();
    var renewed =
        transactions.execute(
            status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
    assertThat(renewed.getExpiresAt()).isEqualTo(event.periodEnd());
  }

  @Test
  void concurrentRenewalAndCancellationLeaveAValidSerialOutcome() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "rc-" + ownerId, SubscriptionPlan.MONTHLY);
    var occupying =
        transactions.execute(
            status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
    Instant originalEnd = occupying.getExpiresAt();
    clock.setInstant(originalEnd);
    Outcome outcome =
        run(
            2,
            index ->
                () ->
                    index == 0
                        ? subscriptions.renew(ownerId)
                        : subscriptions.cancelAutoRenewal(ownerId));
    assertThat(outcome.unexpected).isEmpty();
    var current =
        transactions.execute(
            status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
    boolean renewedThenCancelled =
        current.getExpiresAt().isAfter(originalEnd) && !current.isAutoRenewEnabled();
    boolean cancelledWithoutRenewal =
        current.getExpiresAt().equals(originalEnd) && !current.isAutoRenewEnabled();
    boolean renewedAndStillRenewing =
        current.getExpiresAt().isAfter(originalEnd) && current.isAutoRenewEnabled();
    assertThat(renewedThenCancelled || cancelledWithoutRenewal || renewedAndStillRenewing).isTrue();
  }

  @Test
  void concurrentRenewalAndStaleExpirationKeepOneGrant() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "re-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant expires =
        transactions
            .execute(status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow())
            .getExpiresAt();
    clock.setInstant(expires);
    Outcome outcome =
        run(
            2,
            index ->
                () ->
                    index == 0
                        ? subscriptions.renew(ownerId)
                        : subscriptions.purchase(
                            ownerId, "after-" + ownerId, SubscriptionPlan.YEARLY));
    assertThat(outcome.unexpected).isEmpty();
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
  }

  @Test
  void concurrentLifetimeUpgradeAndRenewalLeaveOneOccupyingGrant() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "lu-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant expires =
        transactions
            .execute(status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow())
            .getExpiresAt();
    clock.setInstant(expires.minusSeconds(60));
    Outcome outcome =
        run(
            2,
            index ->
                () ->
                    index == 0
                        ? subscriptions.purchase(
                            ownerId, "life-" + ownerId, SubscriptionPlan.LIFETIME)
                        : subscriptions.renew(ownerId));
    assertThat(outcome.unexpected).isEmpty();
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
    var occupying =
        transactions.execute(
            status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
    assertThat(occupying.getPlan()).isIn(SubscriptionPlan.LIFETIME, SubscriptionPlan.MONTHLY);
  }

  @Test
  void concurrentLifetimeRefundAndPreviousRevocationNeverRestoreARevokedGrant() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "rv-" + ownerId, SubscriptionPlan.YEARLY);
    var yearly =
        transactions.execute(
            status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
    subscriptions.purchase(ownerId, "lv-" + ownerId, SubscriptionPlan.LIFETIME);
    Outcome outcome =
        run(
            2,
            index ->
                () ->
                    index == 0
                        ? subscriptions.refundFull(
                            ownerId,
                            SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId))
                        : subscriptions.apply(
                            ownerId,
                            mockPayments.revoke(
                                yearly.getProviderSubscriptionId(), yearly.getStartedAt())));
    assertThat(outcome.unexpected).isEmpty();
    var restored = subscriptionRows.findById(yearly.getId()).orElseThrow();
    assertThat(restored.getStatus())
        .isIn(
            life.awordlater.subscription.model.SubscriptionStatus.REVOKED,
            life.awordlater.subscription.model.SubscriptionStatus.ACTIVE,
            life.awordlater.subscription.model.SubscriptionStatus.SUPERSEDED);
    if (restored.getStatus() == life.awordlater.subscription.model.SubscriptionStatus.REVOKED) {
      assertThat(occupyingCount(ownerId)).isZero();
    }
  }

  @Test
  void entitlementResolutionDuringSubscriptionUpdateDoesNotThrow() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "er-" + ownerId, SubscriptionPlan.MONTHLY);
    Outcome outcome =
        run(
            2,
            index ->
                () -> {
                  if (index == 0) {
                    return subscriptions.cancelAutoRenewal(ownerId);
                  }
                  entitlements.resolve(ownerId);
                  return new EventProcessingResult(EventProcessingOutcome.APPLIED, null, "resolve");
                });
    assertThat(outcome.unexpected).isEmpty();
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void concurrentPurchasesReuseTheSameRequestIdAcrossAccounts() throws Exception {
    UUID first = owner();
    UUID second = owner();
    Outcome outcome =
        run(
            2,
            index ->
                () ->
                    subscriptions.purchase(
                        index == 0 ? first : second, "12345", SubscriptionPlan.MONTHLY));
    assertThat(outcome.applied).isEqualTo(2);
    assertThat(outcome.unexpected).isEmpty();
    assertThat(occupyingCount(first)).isEqualTo(1);
    assertThat(occupyingCount(second)).isEqualTo(1);
    assertThat(
            SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, first, "12345")
                .providerEventId())
        .isNotEqualTo(
            SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, second, "12345")
                .providerEventId());
  }

  @Test
  void concurrentPartialRefundsThatReachTheOriginalAmountRevokeOnce() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "eq-" + ownerId, SubscriptionPlan.MONTHLY);
    String txn = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    Outcome outcome =
        run(
            2,
            index ->
                () ->
                    subscriptions.refundPartial(
                        ownerId, txn, "eq-" + index, index == 0 ? "4.0000" : "5.9900"));
    assertThat(outcome.applied).isEqualTo(2);
    assertThat(outcome.unexpected).isEmpty();
    assertThat(refundedAmount(ownerId)).isEqualByComparingTo("9.9900");
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    assertThat(occupyingCount(ownerId)).isZero();
  }

  @Test
  void failedRetryRacingAnActiveReservationDoesNotChargeTwice() throws Exception {
    UUID ownerId = owner();
    subscriptions.failPurchase(ownerId, "fail-a-" + ownerId, SubscriptionPlan.MONTHLY);
    purchaseRequests.reserve(
        new life.awordlater.subscription.model.PurchaseRequest(
            ownerId, "active-b-" + ownerId, SubscriptionPlan.MONTHLY));
    int before = mockPayments.chargeCount();
    int invocations = mockPayments.purchaseInvocations();
    Outcome outcome =
        run(
            4,
            () -> subscriptions.purchase(ownerId, "fail-a-" + ownerId, SubscriptionPlan.MONTHLY));
    assertThat(outcome.conflicts).isEqualTo(4);
    assertThat(outcome.unexpected).isEmpty();
    assertThat(mockPayments.chargeCount()).isEqualTo(before);
    assertThat(mockPayments.purchaseInvocations()).isEqualTo(invocations);
    assertThat(occupyingCount(ownerId)).isZero();
  }

  @Test
  void concurrentFailedRetriesChargeOnce() throws Exception {
    UUID ownerId = owner();
    subscriptions.failPurchase(ownerId, "retry-" + ownerId, SubscriptionPlan.MONTHLY);
    int before = mockPayments.chargeCount();
    Outcome outcome =
        run(4, () -> subscriptions.purchase(ownerId, "retry-" + ownerId, SubscriptionPlan.MONTHLY));
    assertThat(outcome.applied).isEqualTo(1);
    assertThat(outcome.replayed).isEqualTo(3);
    assertThat(outcome.conflicts).isZero();
    assertThat(outcome.unexpected).isEmpty();
    assertThat(mockPayments.chargeCount()).isEqualTo(before + 1);
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
  }

  @Test
  void concurrentPurchasesAfterStaleActiveExpirationCreateOneGrant() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "st-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant expires =
        transactions
            .execute(status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow())
            .getExpiresAt();
    clock.setInstant(expires);
    Outcome outcome =
        run(
            2,
            index ->
                () ->
                    subscriptions.purchase(
                        ownerId,
                        "fresh-" + index + "-" + ownerId,
                        index == 0 ? SubscriptionPlan.MONTHLY : SubscriptionPlan.YEARLY));
    assertThat(outcome.applied).isEqualTo(1);
    assertThat(outcome.conflicts).isEqualTo(1);
    assertThat(outcome.unexpected).isEmpty();
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
  }

  private UUID owner() {
    return SubscriptionPersistenceSupport.createAccount(transactions, accounts);
  }

  private Outcome run(int threads, Callable<EventProcessingResult> task) throws Exception {
    return run(threads, index -> task);
  }

  private Outcome run(
      int threads, java.util.function.IntFunction<Callable<EventProcessingResult>> factory)
      throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<EventProcessingResult>> futures = new ArrayList<>();
    for (int index = 0; index < threads; index++) {
      Callable<EventProcessingResult> task = factory.apply(index);
      futures.add(
          pool.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return task.call();
              }));
    }
    start.countDown();
    Outcome outcome = new Outcome();
    for (Future<EventProcessingResult> future : futures) {
      try {
        EventProcessingResult result = future.get(20, TimeUnit.SECONDS);
        switch (result.outcome()) {
          case APPLIED -> outcome.applied++;
          case REPLAYED -> outcome.replayed++;
          case CONFLICT -> outcome.conflicts++;
          case IGNORED -> outcome.ignored++;
          case UNRESOLVED -> outcome.unresolved++;
          case RECONCILIATION_REQUIRED -> outcome.unresolved++;
        }
      } catch (Exception exception) {
        Throwable cause = exception.getCause() == null ? exception : exception.getCause();
        if (cause instanceof BusinessException business
            && (business.errorCode() == ErrorCode.SUBSCRIPTION_CONFLICT
                || business.errorCode() == ErrorCode.SUBSCRIPTION_NOT_FOUND
                || business.errorCode() == ErrorCode.INVALID_REFUND
                || business.errorCode() == ErrorCode.EVENT_PAYLOAD_CONFLICT)) {
          outcome.conflicts++;
        } else {
          outcome.unexpected.add(cause);
        }
      }
    }
    pool.shutdownNow();
    return outcome;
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

  private int historyCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from subscription_transactions where owner_id = ?",
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private java.math.BigDecimal refundedAmount(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select coalesce(sum(amount), 0) from subscription_transactions
        where owner_id = ? and event_type = 'REFUND_PARTIAL'
        """,
        java.math.BigDecimal.class,
        ownerId);
  }

  private static final class Outcome {
    int applied;
    int replayed;
    int conflicts;
    int ignored;
    int unresolved;
    final List<Throwable> unexpected = new ArrayList<>();
  }
}
