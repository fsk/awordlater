package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionStatus;
import life.awordlater.subscription.provider.MockPaymentProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.service.EntitlementService;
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
class SubscriptionLifecycleRollbackIT {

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

  @BeforeEach
  void resetClock() {
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
  }

  @AfterEach
  void dropTestTriggers() {
    jdbc.execute(
        "drop trigger if exists awordlater_fail_subscription_history on subscription_transactions");
    jdbc.execute("drop function if exists awordlater_fail_subscription_history()");
  }

  @Test
  void historyConflictRollsBackSubscriptionInsert() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    String requestId = "rb-" + ownerId;
    subscriptions.purchase(ownerId, requestId, SubscriptionPlan.MONTHLY);
    var original = SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, ownerId, requestId);
    var conflict = mockPayments.conflict(original);

    assertThatThrownBy(() -> subscriptions.apply(ownerId, conflict))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    assertThat(count("subscriptions", ownerId)).isEqualTo(1);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(count("subscription_transactions", ownerId)).isEqualTo(1);
  }

  @Test
  void invalidRefundDoesNotChangeSubscriptionState() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    subscriptions.purchase(ownerId, "ok-" + ownerId, SubscriptionPlan.MONTHLY);
    assertThatThrownBy(
            () ->
                subscriptions.refundPartial(
                    ownerId,
                    SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId),
                    "bad-refund",
                    "99.0000"))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.INVALID_REFUND);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(count("subscriptions", ownerId)).isEqualTo(1);
  }

  @Test
  void historyInsertFailureRollsBackTheNewSubscription() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    failHistoryInserts(null);

    assertThatThrownBy(
            () -> subscriptions.purchase(ownerId, "hf-" + ownerId, SubscriptionPlan.MONTHLY))
        .isInstanceOf(RuntimeException.class)
        .satisfies(this::assertHistoryTriggerFailure);
    assertThat(count("subscriptions", ownerId)).isZero();
    assertThat(count("subscription_transactions", ownerId)).isZero();
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
  }

  @Test
  void historyInsertFailureRollsBackLifetimeUpgrade() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    subscriptions.purchase(ownerId, "keep-" + ownerId, SubscriptionPlan.MONTHLY);
    failHistoryInserts(null);

    assertThatThrownBy(
            () -> subscriptions.purchase(ownerId, "life-hf-" + ownerId, SubscriptionPlan.LIFETIME))
        .isInstanceOf(RuntimeException.class)
        .satisfies(this::assertHistoryTriggerFailure);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(count("subscriptions", ownerId)).isEqualTo(1);
    String status =
        jdbc.queryForObject(
            "select status from subscriptions where owner_id = ?", String.class, ownerId);
    assertThat(status).isEqualTo("ACTIVE");
  }

  @Test
  void historyInsertFailureRollsBackRenewal() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    subscriptions.purchase(ownerId, "rn-" + ownerId, SubscriptionPlan.MONTHLY);
    SubscriptionEntity occupying = occupying(ownerId);
    Instant originalEnd = occupying.getExpiresAt();
    clock.setInstant(originalEnd);
    failHistoryInserts(null);

    assertThatThrownBy(() -> subscriptions.renew(ownerId))
        .isInstanceOf(RuntimeException.class)
        .satisfies(this::assertHistoryTriggerFailure);
    SubscriptionEntity unchanged = occupying(ownerId);
    assertThat(unchanged.getExpiresAt()).isEqualTo(originalEnd);
    assertThat(unchanged.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(count("subscription_transactions", ownerId)).isEqualTo(1);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
  }

  @Test
  void historyInsertFailureRollsBackPartialRefund() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    subscriptions.purchase(ownerId, "pr-" + ownerId, SubscriptionPlan.MONTHLY);
    failHistoryInserts(null);

    assertThatThrownBy(
            () ->
                subscriptions.refundPartial(
                    ownerId,
                    SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId),
                    "pr-refund",
                    "1.0000"))
        .isInstanceOf(RuntimeException.class)
        .satisfies(this::assertHistoryTriggerFailure);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(count("subscription_transactions", ownerId)).isEqualTo(1);
  }

  @Test
  void restorationHistoryFailureRollsBackLifetimeRefund() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    subscriptions.purchase(ownerId, "yr-" + ownerId, SubscriptionPlan.YEARLY);
    UUID yearlyId = occupying(ownerId).getId();
    subscriptions.purchase(ownerId, "lt-" + ownerId, SubscriptionPlan.LIFETIME);
    failHistoryInserts("PREVIOUS_SUBSCRIPTION_RESTORED");

    assertThatThrownBy(
            () ->
                subscriptions.refundFull(
                    ownerId,
                    SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId)))
        .isInstanceOf(RuntimeException.class)
        .satisfies(this::assertHistoryTriggerFailure);
    SubscriptionEntity lifetime = occupying(ownerId);
    assertThat(lifetime.getPlan()).isEqualTo(SubscriptionPlan.LIFETIME);
    assertThat(lifetime.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(subscriptionRows.findById(yearlyId).orElseThrow().getStatus())
        .isEqualTo(SubscriptionStatus.SUPERSEDED);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    assertThat(count("subscription_transactions", ownerId)).isEqualTo(2);
  }

  @Test
  void anotherAccountCannotReplayOrRenewAForeignGrant() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID otherId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    String requestId = "own-" + ownerId;
    subscriptions.purchase(ownerId, requestId, SubscriptionPlan.MONTHLY);
    var event = SubscriptionPersistenceSupport.chargedPurchaseEvent(jdbc, ownerId, requestId);

    assertThatThrownBy(() -> subscriptions.apply(otherId, event))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_NOT_FOUND);
    assertThat(entitlements.resolve(otherId).isPremium()).isFalse();
    assertThat(count("subscriptions", otherId)).isZero();
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  private void failHistoryInserts(String eventType) {
    String predicate = eventType == null ? "true" : "new.event_type = '" + eventType + "'";
    jdbc.execute(
        """
        create function awordlater_fail_subscription_history() returns trigger language plpgsql as $$
        begin
          if %s then
            raise exception 'AWORDLATER_TEST_SUBSCRIPTION_HISTORY';
          end if;
          return new;
        end;
        $$
        """
            .formatted(predicate));
    jdbc.execute(
        """
        create trigger awordlater_fail_subscription_history
        before insert on subscription_transactions
        for each row execute function awordlater_fail_subscription_history()
        """);
  }

  private void assertHistoryTriggerFailure(Throwable failure) {
    var classified = new PersistenceExceptionClassifier().classify(failure);
    assertThat(classified.sqlState()).isEqualTo("P0001");
    assertThat(rootMessage(failure)).contains("AWORDLATER_TEST_SUBSCRIPTION_HISTORY");
  }

  private static String rootMessage(Throwable failure) {
    Throwable current = failure;
    while (current.getCause() != null && current.getCause() != current) {
      current = current.getCause();
    }
    return current.getMessage() == null ? "" : current.getMessage();
  }

  private SubscriptionEntity occupying(UUID ownerId) {
    return transactions.execute(
        status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
  }

  private int count(String table, UUID ownerId) {
    Integer value =
        jdbc.queryForObject(
            "select count(*) from " + table + " where owner_id = ?", Integer.class, ownerId);
    return value == null ? 0 : value;
  }
}
