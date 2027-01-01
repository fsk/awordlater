package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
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
import life.awordlater.subscription.model.RenewalRequestStatus;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.provider.MockPaymentProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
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
class SubscriptionRenewalRecoveryIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionService subscriptions;
  @Autowired SubscriptionRepository subscriptionRows;
  @Autowired MockPaymentProvider mockPayments;
  @Autowired MutableClockConfiguration.MutableClock clock;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired life.awordlater.subscription.service.SubscriptionRenewalRequestService renewalRequests;

  @BeforeEach
  void reset() {
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
    mockPayments.clearRenewalHooks();
  }

  @AfterEach
  void clear() {
    mockPayments.clearRenewalHooks();
  }

  @Test
  void waitingTimeoutDoesNotChargeAgainWhenReplayIsUnsupported() throws Exception {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt());
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    mockPayments.setIdempotentRenewalReplay(false);
    int renewalsBefore = mockPayments.renewInvocations();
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
      Future<String> first = pool.submit(() -> subscriptions.renew(command).outcome().name());
      assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
      assertThatThrownBy(() -> subscriptions.renew(command))
          .isInstanceOf(BusinessException.class)
          .extracting(exception -> ((BusinessException) exception).errorCode())
          .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
      assertThat(mockPayments.renewInvocations()).isEqualTo(renewalsBefore + 1);
      String status =
          jdbc.queryForObject(
              """
              select status from subscription_renewal_requests
              where owner_id = ? and command_id = ?
              """,
              String.class,
              ownerId,
              command.commandId());
      assertThat(status).isEqualTo(RenewalRequestStatus.PROVIDER_OUTCOME_UNKNOWN.name());
      release.countDown();
      assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("APPLIED");
      assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void unknownOutcomeDoesNotCreateASyntheticPayment() {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt());
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    mockPayments.setIdempotentRenewalReplay(false);
    var reserved = renewalRequests.reserve(command);
    renewalRequests.claim(ownerId, command.commandId(), reserved.getAttemptId());
    renewalRequests.markProviderOutcomeUnknown(
        ownerId, command.commandId(), reserved.getAttemptId());
    assertThatThrownBy(() -> subscriptions.renew(command))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
    assertThat(renewalPaymentCount(ownerId)).isZero();
    Integer charged =
        jdbc.queryForObject(
            """
            select count(*) from subscription_renewal_requests
            where owner_id = ? and provider_event_id is not null
            """,
            Integer.class,
            ownerId);
    assertThat(charged).isZero();
  }

  @Test
  void restartFinalizesAPersistedChargeWithoutASecondProviderCall() {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt());
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    int before = mockPayments.renewInvocations();
    assertThat(subscriptions.renew(command).outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    jdbc.update(
        """
        update subscription_renewal_requests
        set status = 'CHARGED'
        where owner_id = ? and command_id = ?
        """,
        ownerId,
        command.commandId());
    assertThat(subscriptions.renew(command).outcome())
        .isIn(EventProcessingOutcome.APPLIED, EventProcessingOutcome.REPLAYED);
    assertThat(mockPayments.renewInvocations()).isEqualTo(before + 1);
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
  }

  @Test
  void idempotentReplayUsesTheSamePaymentAttempt() {
    UUID ownerId = purchasedMonthly();
    clock.setInstant(occupying(ownerId).getExpiresAt());
    RenewalCommand command = subscriptions.captureRenewal(ownerId);
    assertThat(subscriptions.renew(command).outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    Instant renewedEnd = occupying(ownerId).getExpiresAt();
    assertThat(subscriptions.renew(command).outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(occupying(ownerId).getExpiresAt()).isEqualTo(renewedEnd);
    assertThat(renewalPaymentCount(ownerId)).isEqualTo(1);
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
