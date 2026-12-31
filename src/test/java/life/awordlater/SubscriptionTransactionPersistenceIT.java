package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.shared.exception.PersistenceFailure;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionTransactionEntity;
import life.awordlater.subscription.model.SubscriptionEventOrigin;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionTransactionStatus;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.repository.SubscriptionTransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class SubscriptionTransactionPersistenceIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionRepository subscriptions;
  @Autowired SubscriptionTransactionRepository transactionsHistory;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired PersistenceExceptionClassifier classifier;

  @Test
  void persistsHistoryAllowsTransactionIdReuseAndOrdersByRecordedAt() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionPersistenceSupport.monthly(ownerId, "hist-" + ownerId))
                    .getId());

    transactions.executeWithoutResult(
        status -> {
          transactionsHistory.save(
              SubscriptionPersistenceSupport.purchaseHistory(
                  ownerId,
                  subscriptionId,
                  "evt-1-" + ownerId,
                  SubscriptionPersistenceSupport.START));
          transactionsHistory.save(
              SubscriptionTransactionEntity.builder()
                  .ownerId(ownerId)
                  .subscriptionId(subscriptionId)
                  .provider(SubscriptionProvider.MOCK)
                  .providerEventId("evt-2-" + ownerId)
                  .providerTransactionId("refund-txn-" + ownerId)
                  .eventFingerprint("b".repeat(64))
                  .eventOrigin(SubscriptionEventOrigin.PROVIDER)
                  .eventType(SubscriptionEventType.REFUND_PARTIAL)
                  .status(SubscriptionTransactionStatus.APPLIED)
                  .amount(new BigDecimal("1.00"))
                  .currency("USD")
                  .occurredAt(SubscriptionPersistenceSupport.START.plusSeconds(5))
                  .recordedAt(SubscriptionPersistenceSupport.START.plusSeconds(5))
                  .build());
        });

    assertThat(
            transactionsHistory
                .findBySubscriptionIdOrderByRecordedAtAscIdAsc(
                    subscriptionId, PageRequest.of(0, 10))
                .getContent())
        .extracting(SubscriptionTransactionEntity::getEventType)
        .containsExactly(
            SubscriptionEventType.PURCHASE_SUCCEEDED, SubscriptionEventType.REFUND_PARTIAL);
    Integer purchaseAmount =
        jdbc.queryForObject(
            """
            select count(*) from subscription_transactions
            where subscription_id = ? and event_type = 'PURCHASE_SUCCEEDED' and amount = 10.00
            """,
            Integer.class,
            subscriptionId);
    assertThat(purchaseAmount).isEqualTo(1);
  }

  @Test
  void rejectsDuplicateProviderEventAndCrossAccountOwnership() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID otherOwner = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(SubscriptionPersistenceSupport.monthly(ownerId, "own-" + ownerId))
                    .getId());
    transactions.executeWithoutResult(
        status ->
            transactionsHistory.save(
                SubscriptionPersistenceSupport.purchaseHistory(
                    ownerId,
                    subscriptionId,
                    "dup-" + ownerId,
                    SubscriptionPersistenceSupport.START)));

    assertConstraint(
        () ->
            transactions.executeWithoutResult(
                status ->
                    transactionsHistory.save(
                        SubscriptionPersistenceSupport.purchaseHistory(
                            ownerId,
                            subscriptionId,
                            "dup-" + ownerId,
                            SubscriptionPersistenceSupport.START.plusSeconds(1)))),
        "23505",
        "uq_subscription_transactions_provider_event");

    assertConstraint(
        () ->
            transactions.executeWithoutResult(
                status ->
                    transactionsHistory.save(
                        SubscriptionPersistenceSupport.purchaseHistory(
                            otherOwner,
                            subscriptionId,
                            "cross-" + otherOwner,
                            SubscriptionPersistenceSupport.START))),
        "23503",
        "fk_subscription_transactions_subscription_owner");
  }

  @Test
  void rejectsMissingParentsAndInvalidMoneyOrFingerprintThroughJdbc() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionPersistenceSupport.monthly(ownerId, "jdbc-" + ownerId))
                    .getId());

    assertConstraint(
        () ->
            insertHistory(
                UUID.randomUUID(), subscriptionId, "missing-owner", "a".repeat(64), "10.00", "USD"),
        "23503",
        "fk_subscription_transactions_owner");
    assertConstraint(
        () ->
            insertHistory(
                ownerId, UUID.randomUUID(), "missing-sub", "a".repeat(64), "10.00", "USD"),
        "23503",
        "fk_subscription_transactions_subscription_owner");
    assertConstraint(
        () -> insertHistory(ownerId, subscriptionId, "bad-fp", "XYZ", "10.00", "USD"),
        "23514",
        "ck_subscription_transactions_fingerprint");
    assertConstraint(
        () -> insertHistory(ownerId, subscriptionId, "short-fp", "a".repeat(63), "10.00", "USD"),
        "23514",
        "ck_subscription_transactions_fingerprint");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscription_transactions(
                    id, owner_id, subscription_id, provider, provider_event_id, event_fingerprint,
                    event_origin, event_type, status, occurred_at, recorded_at,
                    coverage_start_at, coverage_end_at, purchased_plan)
                values (?, ?, ?, 'APPLE', ?, ?, 'PROVIDER', 'PURCHASE_SUCCEEDED', 'APPLIED', ?, ?,
                        ?, ?, 'MONTHLY')
                """,
                UUID.randomUUID(),
                ownerId,
                subscriptionId,
                "bad-provider-" + ownerId,
                "a".repeat(64),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.MONTH_END)),
        "23514",
        "ck_subscription_transactions_provider");
    assertConstraint(
        () -> insertHistory(ownerId, subscriptionId, "neg", "c".repeat(64), "-1.00", "USD"),
        "23514",
        "ck_subscription_transactions_amount_non_negative");
    assertConstraint(
        () -> insertHistory(ownerId, subscriptionId, "pair", "d".repeat(64), "1.00", null),
        "23514",
        "ck_subscription_transactions_amount_currency");
  }

  @Test
  void allowsNullSubscriptionForFailedPurchaseAndRejectsRequiredNull() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    jdbc.update(
        """
        insert into subscription_transactions(
            id, owner_id, subscription_id, provider, provider_event_id, event_fingerprint,
            event_origin, event_type, status, occurred_at, recorded_at)
        values (?, ?, null, 'MOCK', ?, ?, 'PROVIDER', 'PURCHASE_FAILED', 'FAILED', ?, ?)
        """,
        UUID.randomUUID(),
        ownerId,
        "failed-" + ownerId,
        "e".repeat(64),
        java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
        java.sql.Timestamp.from(SubscriptionPersistenceSupport.START));

    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscription_transactions(
                    id, owner_id, subscription_id, provider, provider_event_id, event_fingerprint,
                    event_origin, event_type, status, occurred_at, recorded_at,
                    coverage_start_at, coverage_end_at, purchased_plan)
                values (?, ?, null, 'MOCK', ?, ?, 'PROVIDER', 'PURCHASE_SUCCEEDED', 'APPLIED', ?, ?,
                        ?, ?, 'MONTHLY')
                """,
                UUID.randomUUID(),
                ownerId,
                "need-sub-" + ownerId,
                "f".repeat(64),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.MONTH_END)),
        "23514",
        "ck_subscription_transactions_subscription_required");
  }

  @Test
  void numericColumnCoercesScaleWhileJavaRejectsExcessPrecision() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionPersistenceSupport.monthly(ownerId, "scale-" + ownerId))
                    .getId());
    jdbc.update(
        """
        insert into subscription_transactions(
            id, owner_id, subscription_id, provider, provider_event_id, event_fingerprint,
            event_origin, event_type, status, amount, currency, occurred_at, recorded_at,
            coverage_start_at, coverage_end_at, purchased_plan)
        values (?, ?, ?, 'MOCK', ?, ?, 'PROVIDER', 'PURCHASE_SUCCEEDED', 'APPLIED', 1.23456, 'USD', ?, ?,
                ?, ?, 'MONTHLY')
        """,
        UUID.randomUUID(),
        ownerId,
        subscriptionId,
        "scale-" + ownerId,
        "1".repeat(64),
        java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
        java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
        java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
        java.sql.Timestamp.from(SubscriptionPersistenceSupport.MONTH_END));
    BigDecimal stored =
        jdbc.queryForObject(
            "select amount from subscription_transactions where provider_event_id = ?",
            BigDecimal.class,
            "scale-" + ownerId);
    assertThat(stored).isEqualByComparingTo("1.2346");

    assertThatThrownBy(
            () ->
                SubscriptionTransactionEntity.builder()
                    .ownerId(ownerId)
                    .subscriptionId(subscriptionId)
                    .provider(SubscriptionProvider.MOCK)
                    .providerEventId("java-scale")
                    .eventFingerprint("2".repeat(64))
                    .eventOrigin(SubscriptionEventOrigin.PROVIDER)
                    .eventType(SubscriptionEventType.PURCHASE_SUCCEEDED)
                    .status(SubscriptionTransactionStatus.APPLIED)
                    .amount(new BigDecimal("1.23456"))
                    .currency("USD")
                    .occurredAt(SubscriptionPersistenceSupport.START)
                    .recordedAt(SubscriptionPersistenceSupport.START)
                    .build())
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void immutableHistoryDoesNotIssueUpdatesAndRestrictsDeletes() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(SubscriptionPersistenceSupport.monthly(ownerId, "imm-" + ownerId))
                    .getId());
    UUID historyId =
        transactions.execute(
            status ->
                transactionsHistory
                    .save(
                        SubscriptionPersistenceSupport.purchaseHistory(
                            ownerId,
                            subscriptionId,
                            "imm-" + ownerId,
                            SubscriptionPersistenceSupport.START))
                    .getId());

    transactions.executeWithoutResult(
        status -> {
          SubscriptionTransactionEntity loaded =
              transactionsHistory.findById(historyId).orElseThrow();
          transactionsHistory.save(loaded);
        });
    String eventId =
        jdbc.queryForObject(
            "select provider_event_id from subscription_transactions where id = ?",
            String.class,
            historyId);
    assertThat(eventId).isEqualTo("imm-" + ownerId);

    assertConstraint(
        () -> jdbc.update("delete from subscriptions where id = ?", subscriptionId),
        "23503",
        "fk_subscription_transactions_subscription_owner");

    assertThat(
            jdbc.update(
                "update subscription_transactions set recorded_at = recorded_at where id = ?",
                historyId))
        .isEqualTo(1);
  }

  @Test
  void rejectsPaddedProviderIdentifiersAndPersistsMaximumAmount() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(SubscriptionPersistenceSupport.monthly(ownerId, "id-" + ownerId))
                    .getId());
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscription_transactions(
                    id, owner_id, subscription_id, provider, provider_event_id, event_fingerprint,
                    event_origin, event_type, status, occurred_at, recorded_at,
                    coverage_start_at, coverage_end_at, purchased_plan)
                values (?, ?, ?, 'MOCK', ' padded', ?, 'PROVIDER', 'PURCHASE_SUCCEEDED', 'APPLIED', ?, ?,
                        ?, ?, 'MONTHLY')
                """,
                UUID.randomUUID(),
                ownerId,
                subscriptionId,
                "a".repeat(64),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.MONTH_END)),
        "23514",
        "ck_subscription_transactions_provider_event");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscription_transactions(
                    id, owner_id, subscription_id, provider, provider_event_id,
                    provider_transaction_id, event_fingerprint, event_origin, event_type, status,
                    occurred_at, recorded_at, coverage_start_at, coverage_end_at, purchased_plan)
                values (?, ?, ?, 'MOCK', ?, 'txn ', ?, 'PROVIDER', 'PURCHASE_SUCCEEDED', 'APPLIED', ?, ?,
                        ?, ?, 'MONTHLY')
                """,
                UUID.randomUUID(),
                ownerId,
                subscriptionId,
                "trail-" + ownerId,
                "b".repeat(64),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.MONTH_END)),
        "23514",
        "ck_subscription_transactions_provider_transaction_id");

    transactions.executeWithoutResult(
        status ->
            transactionsHistory.save(
                SubscriptionTransactionEntity.builder()
                    .ownerId(ownerId)
                    .subscriptionId(subscriptionId)
                    .provider(SubscriptionProvider.MOCK)
                    .providerEventId("max-" + ownerId)
                    .eventFingerprint("c".repeat(64))
                    .eventOrigin(SubscriptionEventOrigin.PROVIDER)
                    .eventType(SubscriptionEventType.PURCHASE_SUCCEEDED)
                    .status(SubscriptionTransactionStatus.APPLIED)
                    .amount(new BigDecimal("999999999999999.9999"))
                    .currency("USD")
                    .occurredAt(SubscriptionPersistenceSupport.START)
                    .recordedAt(SubscriptionPersistenceSupport.START)
                    .coverageStartAt(SubscriptionPersistenceSupport.START)
                    .coverageEndAt(SubscriptionPersistenceSupport.MONTH_END)
                    .purchasedPlan(life.awordlater.subscription.model.SubscriptionPlan.MONTHLY)
                    .build()));
    BigDecimal stored =
        jdbc.queryForObject(
            "select amount from subscription_transactions where provider_event_id = ?",
            BigDecimal.class,
            "max-" + ownerId);
    assertThat(stored).isEqualByComparingTo("999999999999999.9999");
  }

  @Test
  void conflictingFingerprintOnSameEventIdentityIsDetectableAfterUniqueViolation() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(SubscriptionPersistenceSupport.monthly(ownerId, "fp-" + ownerId))
                    .getId());
    SubscriptionTransactionEntity first =
        SubscriptionPersistenceSupport.purchaseHistory(
            ownerId, subscriptionId, "same-event", SubscriptionPersistenceSupport.START);
    transactions.executeWithoutResult(status -> transactionsHistory.save(first));

    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscription_transactions(
                    id, owner_id, subscription_id, provider, provider_event_id, event_fingerprint,
                    event_origin, event_type, status, occurred_at, recorded_at,
                    coverage_start_at, coverage_end_at, purchased_plan)
                values (?, ?, ?, 'MOCK', 'same-event', ?, 'PROVIDER', 'PURCHASE_SUCCEEDED', 'APPLIED', ?, ?,
                        ?, ?, 'MONTHLY')
                """,
                UUID.randomUUID(),
                ownerId,
                subscriptionId,
                "9".repeat(64),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                java.sql.Timestamp.from(SubscriptionPersistenceSupport.MONTH_END)),
        "23505",
        "uq_subscription_transactions_provider_event");

    SubscriptionTransactionEntity stored =
        transactionsHistory
            .findByProviderAndProviderEventId(SubscriptionProvider.MOCK, "same-event")
            .orElseThrow();
    assertThat(stored.sameFingerprint(first.getEventFingerprint())).isTrue();
    assertThat(stored.sameFingerprint("9".repeat(64))).isFalse();
  }

  private void insertHistory(
      UUID ownerId,
      UUID subscriptionId,
      String eventId,
      String fingerprint,
      String amount,
      String currency) {
    jdbc.update(
        """
        insert into subscription_transactions(
            id, owner_id, subscription_id, provider, provider_event_id, event_fingerprint,
            event_origin, event_type, status, amount, currency, occurred_at, recorded_at,
            coverage_start_at, coverage_end_at, purchased_plan)
        values (?, ?, ?, 'MOCK', ?, ?, 'PROVIDER', 'PURCHASE_SUCCEEDED', 'APPLIED', ?::numeric, ?, ?, ?,
                ?, ?, 'MONTHLY')
        """,
        UUID.randomUUID(),
        ownerId,
        subscriptionId,
        eventId,
        fingerprint,
        amount,
        currency,
        java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
        java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
        java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
        java.sql.Timestamp.from(SubscriptionPersistenceSupport.MONTH_END));
  }

  private void assertConstraint(Runnable action, String sqlState, String constraint) {
    assertThatThrownBy(action::run)
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(
            exception -> {
              PersistenceFailure failure = classifier.classify(exception);
              assertThat(failure.sqlState()).isEqualTo(sqlState);
              assertThat(failure.constraintName()).isEqualTo(constraint);
            });
  }
}
