package life.awordlater.subscription;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.entity.SubscriptionTransactionEntity;
import life.awordlater.subscription.model.SubscriptionEventFingerprint;
import life.awordlater.subscription.model.SubscriptionEventOrigin;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionTransactionStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

public final class SubscriptionPersistenceSupport {

  public static final Instant START = Instant.parse("2026-01-01T12:00:00Z");
  public static final Instant MONTH_END = Instant.parse("2026-02-01T12:00:00Z");
  public static final Instant YEAR_END = Instant.parse("2027-01-01T12:00:00Z");
  public static final Instant GRACE_END = Instant.parse("2026-02-04T12:00:00Z");

  private SubscriptionPersistenceSupport() {}

  public static UUID createAccount(TransactionTemplate transactions, AccountRepository accounts) {
    return transactions.execute(
        status ->
            accounts
                .save(
                    AccountEntity.builder()
                        .email(UUID.randomUUID() + "@example.org")
                        .passwordHash("hash")
                        .timeZone("UTC")
                        .premium(false)
                        .build())
                .getId());
  }

  public static SubscriptionTransactionEntity purchaseHistory(
      UUID ownerId, UUID subscriptionId, String eventId, Instant recordedAt) {
    String fingerprint =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            eventId,
            "provider-sub",
            "provider-txn",
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            START,
            START,
            MONTH_END,
            new BigDecimal("10.00"),
            "USD");
    return SubscriptionTransactionEntity.builder()
        .ownerId(ownerId)
        .subscriptionId(subscriptionId)
        .provider(SubscriptionProvider.MOCK)
        .providerEventId(eventId)
        .providerTransactionId("provider-txn")
        .eventFingerprint(fingerprint)
        .eventOrigin(SubscriptionEventOrigin.PROVIDER)
        .eventType(SubscriptionEventType.PURCHASE_SUCCEEDED)
        .status(SubscriptionTransactionStatus.APPLIED)
        .amount(new BigDecimal("10.00"))
        .currency("USD")
        .occurredAt(START)
        .recordedAt(recordedAt)
        .build();
  }

  public static void insertAccount(JdbcTemplate jdbc, UUID accountId) {
    jdbc.update(
        """
        insert into accounts(
            id, email, password_hash, time_zone, premium, created_at, updated_at, version)
        values (?, ?, 'hash', 'UTC', false, ?, ?, 0)
        """,
        accountId,
        accountId + "@example.org",
        java.sql.Timestamp.from(START),
        java.sql.Timestamp.from(START));
  }

  public static UUID insertMonthly(
      JdbcTemplate jdbc, UUID ownerId, String status, String providerSubscriptionId) {
    UUID id = UUID.randomUUID();
    boolean autoRenew =
        !"SUPERSEDED".equals(status)
            && !"EXPIRED".equals(status)
            && !"REVOKED".equals(status)
            && !"REFUNDED".equals(status);
    jdbc.update(
        """
        insert into subscriptions(
            id, owner_id, plan, status, provider, provider_subscription_id,
            started_at, expires_at, auto_renew_enabled, billing_anchor_at,
            created_at, updated_at, version)
        values (?, ?, 'MONTHLY', ?, 'MOCK', ?, ?, ?, ?, ?, ?, ?, 0)
        """,
        id,
        ownerId,
        status,
        providerSubscriptionId,
        java.sql.Timestamp.from(START),
        java.sql.Timestamp.from(MONTH_END),
        autoRenew,
        java.sql.Timestamp.from(START),
        java.sql.Timestamp.from(START),
        java.sql.Timestamp.from(START));
    return id;
  }

  public static SubscriptionEntity monthly(UUID ownerId, String providerSubscriptionId) {
    return SubscriptionEntity.monthly(
        ownerId, SubscriptionProvider.MOCK, providerSubscriptionId, START, MONTH_END);
  }
}
