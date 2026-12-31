package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.RenewalCommand;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.provider.MockPaymentProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionRenewalRequestService;
import life.awordlater.subscription.service.SubscriptionService;
import org.junit.jupiter.api.AfterEach;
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
class SubscriptionRenewalCommandIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionService subscriptions;
  @Autowired SubscriptionRenewalRequestService renewalRequests;
  @Autowired SubscriptionRepository subscriptionRows;
  @Autowired EntitlementService entitlements;
  @Autowired MockPaymentProvider mockPayments;
  @Autowired MutableClockConfiguration.MutableClock clock;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @BeforeEach
  void resetClock() {
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
    mockPayments.clearRenewalHooks();
  }

  @AfterEach
  void clearHooks() {
    mockPayments.clearRenewalHooks();
  }

  @Test
  void sequentialReplayAfterSuccessfulCommitDoesNotBuyTheNextPeriod() {
    UUID ownerId = purchasedMonthly();
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    RenewalCommand command = subscriptions.captureRenewal(ownerId);

    var first = subscriptions.renew(command);
    Instant renewedEnd = occupying(ownerId).getExpiresAt();
    var replay = subscriptions.renew(command);

    assertThat(first.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(replay.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(occupying(ownerId).getExpiresAt()).isEqualTo(renewedEnd);
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
    assertThat(renewedEnd).isAfter(firstEnd);
  }

  @Test
  void delayedRetryOfCompletedCommandDoesNotDeriveANewPeriod() {
    UUID ownerId = purchasedMonthly();
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    subscriptions.renew(command);
    Instant afterFirst = occupying(ownerId).getExpiresAt();
    clock.setInstant(afterFirst);

    var delayed = subscriptions.renew(ownerId, command.commandId());

    assertThat(delayed.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(occupying(ownerId).getExpiresAt()).isEqualTo(afterFirst);
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
  }

  @Test
  void concurrentIdenticalCommandsProduceOneLogicalPayment() throws Exception {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt());
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    CyclicBarrier start = new CyclicBarrier(2);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<String> left = pool.submit(() -> renewOutcome(start, command));
      Future<String> right = pool.submit(() -> renewOutcome(start, command));
      String first = left.get(15, TimeUnit.SECONDS);
      String second = right.get(15, TimeUnit.SECONDS);
      assertThat(first.equals("APPLIED") || first.equals("REPLAYED")).isTrue();
      assertThat(second.equals("APPLIED") || second.equals("REPLAYED")).isTrue();
      assertThat(first.equals("APPLIED") || second.equals("APPLIED")).isTrue();
      assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
      assertThat(mockPayments.renewInvocations()).isGreaterThanOrEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void secondWorkerAfterCommitReplaysTheSameCommand() {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt());
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    assertThat(subscriptions.renew(command).outcome()).isEqualTo(EventProcessingOutcome.APPLIED);

    assertThat(subscriptions.renew(command).outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
  }

  @Test
  void changedPeriodOnTheSameCommandIdIsRejected() {
    UUID ownerId = purchasedMonthly();
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    subscriptions.renew(command);
    RenewalCommand conflicting =
        new RenewalCommand(
            ownerId,
            command.commandId(),
            command.expectedPeriodEnd(),
            command.expectedPeriodEnd().plusSeconds(86400),
            command.plan());

    assertThatThrownBy(() -> subscriptions.renew(conflicting))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
  }

  @Test
  void differentLegitimateFutureRenewalCreatesADistinctPayment() {
    UUID ownerId = purchasedMonthly();
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    subscriptions.renew(ownerId);
    Instant secondEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(secondEnd);

    subscriptions.renew(ownerId);

    assertThat(renewalPaymentCount(ownerId)).isEqualTo(2);
    assertThat(occupying(ownerId).getExpiresAt()).isAfter(secondEnd);
  }

  @Test
  void fullRefundFollowedByNewPurchaseRemainsPossible() {
    UUID ownerId = purchasedMonthly();
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    subscriptions.renew(ownerId);
    String renewalTx = latestRenewalTransactionId(ownerId);
    clock.setInstant(firstEnd.minusSeconds(1));
    subscriptions.refundFull(ownerId, renewalTx);
    clock.setInstant(firstEnd);

    var repurchase = subscriptions.renew(ownerId);

    assertThat(repurchase.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(2);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void partialRefundDoesNotAuthorizeAnotherChargeForTheSameCommand() {
    UUID ownerId = purchasedMonthly();
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    subscriptions.renew(command);
    String renewalTx = latestRenewalTransactionId(ownerId);
    subscriptions.refundPartial(ownerId, renewalTx, "partial-" + ownerId, "1.0000");

    var replay = subscriptions.renew(command);

    assertThat(replay.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
  }

  @Test
  void cancellationBeforeClaimPreventsANewAutomaticCharge() {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt().minusSeconds(1));
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    renewalRequests.reserve(command);

    subscriptions.cancelAutoRenewal(ownerId);

    assertThatThrownBy(() -> subscriptions.renew(command))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
    assertThat(renewalPaymentCount(ownerId)).isZero();
    assertThat(occupying(ownerId).isAutoRenewEnabled()).isFalse();
  }

  @Test
  void successfulPaymentFollowedByCancellationPreservesCoverage() {
    UUID ownerId = purchasedMonthly();
    Instant firstEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(firstEnd);
    subscriptions.renew(ownerId);
    Instant renewedEnd = occupying(ownerId).getExpiresAt();

    subscriptions.cancelAutoRenewal(ownerId);

    assertThat(occupying(ownerId).getExpiresAt()).isEqualTo(renewedEnd);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(occupying(ownerId).isAutoRenewEnabled()).isFalse();
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
  }

  @Test
  void cancellationDuringProviderInvocationStillAppliesTheConfirmedCharge() throws Exception {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt().minusSeconds(1));
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    mockPayments.setRenewalHooks(
        () -> {
          entered.countDown();
          await(release);
        },
        null);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<String> renewal = pool.submit(() -> subscriptions.renew(command).outcome().name());
      assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
      subscriptions.cancelAutoRenewal(ownerId);
      release.countDown();
      assertThat(renewal.get(10, TimeUnit.SECONDS)).isEqualTo("APPLIED");
      assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
      assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
      assertThat(occupying(ownerId).isAutoRenewEnabled()).isFalse();
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void delayedSuccessfulEventAfterCancellationAppliesWhenTheChargeWasAuthorized() {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt().minusSeconds(1));
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    var reserved = renewalRequests.reserve(command);
    renewalRequests.claim(ownerId, command.commandId(), reserved.getAttemptId());
    var event =
        mockPayments.renew(
            reserved.getProviderSubscriptionId(),
            reserved.getPlan(),
            reserved.getExpectedPeriodStart(),
            reserved.getExpectedPeriodEnd(),
            reserved.getPaymentAttemptId());
    renewalRequests.markCharged(ownerId, command.commandId(), reserved.getAttemptId(), event);
    subscriptions.cancelAutoRenewal(ownerId);

    var applied = subscriptions.apply(ownerId, event);

    assertThat(applied.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void unrecognizedRenewalAfterCancellationDoesNotGrantPremium() {
    UUID ownerId = purchasedMonthly();
    Instant end = occupying(ownerId).getExpiresAt();
    subscriptions.cancelAutoRenewal(ownerId);
    clock.setInstant(end);
    var event =
        mockPayments.renew(
            occupying(ownerId).getProviderSubscriptionId(),
            SubscriptionPlan.MONTHLY,
            end,
            end.plusSeconds(86400 * 28),
            "unrecognized-" + ownerId);

    var result = subscriptions.apply(ownerId, event);

    assertThat(result.outcome()).isEqualTo(EventProcessingOutcome.IGNORED);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
  }

  @Test
  void duplicateSuccessfulEventAfterCancellationRemainsIdempotent() {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt());
    subscriptions.renew(ownerId);
    subscriptions.cancelAutoRenewal(ownerId);
    String eventId =
        jdbc.queryForObject(
            """
            select provider_event_id from subscription_transactions
            where owner_id = ? and event_type = 'RENEWAL_SUCCEEDED'
            """,
            String.class,
            ownerId);
    var stored =
        mockPayments.renew(
            occupying(ownerId).getProviderSubscriptionId(),
            SubscriptionPlan.MONTHLY,
            occupying(ownerId).getCurrentPeriodStart(),
            occupying(ownerId).getExpiresAt(),
            jdbc.queryForObject(
                """
                select payment_attempt_id from subscription_renewal_requests
                where owner_id = ?
                """,
                String.class,
                ownerId));

    var replay = subscriptions.apply(ownerId, stored);

    assertThat(replay.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(eventId).isEqualTo(stored.providerEventId());
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
  }

  @Test
  void claimedUnknownRenewalRemainsRecoverableWithoutASecondCharge() {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt());
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    var reserved = renewalRequests.reserve(command);
    renewalRequests.claim(ownerId, command.commandId(), reserved.getAttemptId());
    int invocations = mockPayments.renewInvocations();

    var recovered = subscriptions.recoverRenewal(ownerId, command.commandId());

    assertThat(recovered.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(mockPayments.renewInvocations()).isEqualTo(invocations + 1);
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
    var replay = subscriptions.recoverRenewal(ownerId, command.commandId());
    assertThat(replay.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
  }

  @Test
  void workerPausedBeforeProviderInvocationStillProducesOnePayment() throws Exception {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt());
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    CountDownLatch paused = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    mockPayments.setRenewalHooks(
        () -> {
          paused.countDown();
          await(release);
        },
        null);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<String> first = pool.submit(() -> subscriptions.renew(command).outcome().name());
      assertThat(paused.await(10, TimeUnit.SECONDS)).isTrue();
      release.countDown();
      assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("APPLIED");
      mockPayments.clearRenewalHooks();
      assertThat(subscriptions.renew(command).outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
      assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void workerPausedAfterProviderSuccessBeforePersistenceRecoversOnce() throws Exception {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt());
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    CountDownLatch charged = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    mockPayments.setRenewalHooks(
        null,
        () -> {
          charged.countDown();
          await(release);
        });
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<String> first = pool.submit(() -> subscriptions.renew(command).outcome().name());
      assertThat(charged.await(10, TimeUnit.SECONDS)).isTrue();
      release.countDown();
      assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("APPLIED");
      mockPayments.clearRenewalHooks();
      assertThat(subscriptions.renew(command).outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
      assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  private String renewOutcome(CyclicBarrier start, RenewalCommand command) throws Exception {
    start.await(10, TimeUnit.SECONDS);
    return subscriptions.renew(command).outcome().name();
  }

  private UUID purchasedMonthly() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "buy-" + ownerId, SubscriptionPlan.MONTHLY);
    return ownerId;
  }

  private UUID owner() {
    return transactions.execute(
        status ->
            accounts
                .save(
                    AccountEntity.builder()
                        .email(UUID.randomUUID() + "@example.org")
                        .passwordHash("hash")
                        .timeZone("UTC")
                        .build())
                .getId());
  }

  private SubscriptionEntity occupying(UUID ownerId) {
    return transactions.execute(
        status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
  }

  private int renewalPaymentCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscription_transactions
            where owner_id = ? and event_type = 'RENEWAL_SUCCEEDED' and status = 'APPLIED'
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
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

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("renewal hook timed out");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(exception);
    }
  }
}
