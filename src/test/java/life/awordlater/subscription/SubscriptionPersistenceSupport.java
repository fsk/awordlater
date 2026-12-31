package life.awordlater.subscription;

import java.math.BigDecimal;
import java.sql.Timestamp;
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
import life.awordlater.subscription.model.VerifiedPaymentEvent;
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
            eventId,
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
        .providerTransactionId(eventId)
        .eventFingerprint(fingerprint)
        .eventOrigin(SubscriptionEventOrigin.PROVIDER)
        .eventType(SubscriptionEventType.PURCHASE_SUCCEEDED)
        .status(SubscriptionTransactionStatus.APPLIED)
        .amount(new BigDecimal("10.00"))
        .currency("USD")
        .occurredAt(START)
        .recordedAt(recordedAt)
        .coverageStartAt(START)
        .coverageEndAt(MONTH_END)
        .purchasedPlan(SubscriptionPlan.MONTHLY)
        .providerSubscriptionId("provider-sub")
        .build();
  }

  public static void insertPaidCoverage(
      JdbcTemplate jdbc,
      UUID ownerId,
      UUID subscriptionId,
      SubscriptionPlan plan,
      Instant start,
      Instant end) {
    UUID id = UUID.randomUUID();
    String eventType =
        plan == SubscriptionPlan.LIFETIME ? "LIFETIME_ACTIVATED" : "PURCHASE_SUCCEEDED";
    jdbc.update(
        """
        insert into subscription_transactions(
            id, owner_id, subscription_id, provider, provider_event_id, provider_transaction_id,
            event_fingerprint, event_origin, event_type, status, amount, currency,
            occurred_at, recorded_at, coverage_start_at, coverage_end_at, purchased_plan,
            provider_subscription_id)
        values (?, ?, ?, 'MOCK', ?, ?, ?, 'PROVIDER', ?, 'APPLIED', 9.9900, 'USD',
                ?, ?, ?, ?, ?, ?)
        """,
        id,
        ownerId,
        subscriptionId,
        "pe-" + id,
        "pt-" + id,
        "a".repeat(64),
        eventType,
        java.sql.Timestamp.from(start),
        java.sql.Timestamp.from(start),
        java.sql.Timestamp.from(start),
        end == null ? null : java.sql.Timestamp.from(end),
        plan.name(),
        "ps-" + subscriptionId);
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

  public static String latestChargeTransactionId(JdbcTemplate jdbc, UUID ownerId) {
    return jdbc.queryForObject(
        """
        select t.provider_transaction_id
        from subscription_transactions t
        join subscriptions s on s.id = t.subscription_id
        where t.owner_id = ?
          and t.status = 'APPLIED'
          and t.event_type in ('PURCHASE_SUCCEEDED', 'LIFETIME_ACTIVATED', 'RENEWAL_SUCCEEDED')
        order by case when s.status in ('ACTIVE', 'GRACE_PERIOD') then 0 else 1 end,
                 t.recorded_at desc, t.id desc
        limit 1
        """,
        String.class,
        ownerId);
  }

  public static VerifiedPaymentEvent chargedPurchaseEvent(
      JdbcTemplate jdbc, UUID ownerId, String requestId) {
    return jdbc.queryForObject(
        """
        select provider, provider_event_id, provider_subscription_id, provider_transaction_id,
               plan, occurred_at, period_start, period_end, amount, currency
        from subscription_purchase_requests
        where owner_id = ? and request_id = ?
        """,
        (rs, rowNum) -> {
          SubscriptionPlan plan = SubscriptionPlan.valueOf(rs.getString("plan"));
          return new VerifiedPaymentEvent(
              SubscriptionProvider.valueOf(rs.getString("provider")),
              rs.getString("provider_event_id"),
              rs.getString("provider_subscription_id"),
              rs.getString("provider_transaction_id"),
              null,
              plan == SubscriptionPlan.LIFETIME
                  ? SubscriptionEventType.LIFETIME_ACTIVATED
                  : SubscriptionEventType.PURCHASE_SUCCEEDED,
              plan,
              rs.getTimestamp("occurred_at").toInstant(),
              timestamp(rs.getTimestamp("period_start")),
              timestamp(rs.getTimestamp("period_end")),
              rs.getBigDecimal("amount"),
              rs.getString("currency"));
        },
        ownerId,
        requestId);
  }

  private static Instant timestamp(Timestamp value) {
    return value == null ? null : value.toInstant();
  }
}
