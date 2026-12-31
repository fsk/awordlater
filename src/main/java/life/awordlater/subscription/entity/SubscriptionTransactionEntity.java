package life.awordlater.subscription.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import life.awordlater.shared.persistence.BaseEntity;
import life.awordlater.subscription.model.ProviderIdentifier;
import life.awordlater.subscription.model.SubscriptionEventFingerprint;
import life.awordlater.subscription.model.SubscriptionEventOrigin;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionMoney;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionTransactionStatus;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "subscription_transactions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubscriptionTransactionEntity extends BaseEntity {

  private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "subscription_id")
  private UUID subscriptionId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private SubscriptionProvider provider;

  @Column(name = "provider_event_id", length = 128)
  private String providerEventId;

  @Column(name = "provider_transaction_id", length = 128)
  private String providerTransactionId;

  @Column(name = "event_fingerprint", nullable = false, length = 64)
  private String eventFingerprint;

  @Enumerated(EnumType.STRING)
  @Column(name = "event_origin", nullable = false, length = 16)
  private SubscriptionEventOrigin eventOrigin;

  @Enumerated(EnumType.STRING)
  @Column(name = "event_type", nullable = false, length = 32)
  private SubscriptionEventType eventType;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private SubscriptionTransactionStatus status;

  @Column(precision = 19, scale = 4)
  private BigDecimal amount;

  @Column(length = 3)
  private String currency;

  @Column(name = "occurred_at", nullable = false)
  private Instant occurredAt;

  @Column(name = "recorded_at", nullable = false)
  private Instant recordedAt;

  @Column(name = "original_transaction_id")
  private UUID originalTransactionId;

  @Column(name = "original_provider_transaction_id", length = 128)
  private String originalProviderTransactionId;

  @Column(name = "coverage_start_at")
  private Instant coverageStartAt;

  @Column(name = "coverage_end_at")
  private Instant coverageEndAt;

  @Enumerated(EnumType.STRING)
  @Column(name = "purchased_plan", length = 16)
  private SubscriptionPlan purchasedPlan;

  @Column(name = "provider_subscription_id", length = 128)
  private String providerSubscriptionId;

  @Builder
  private SubscriptionTransactionEntity(
      UUID ownerId,
      UUID subscriptionId,
      SubscriptionProvider provider,
      String providerEventId,
      String providerTransactionId,
      String eventFingerprint,
      SubscriptionEventOrigin eventOrigin,
      SubscriptionEventType eventType,
      SubscriptionTransactionStatus status,
      BigDecimal amount,
      String currency,
      Instant occurredAt,
      Instant recordedAt,
      UUID originalTransactionId,
      String originalProviderTransactionId,
      Instant coverageStartAt,
      Instant coverageEndAt,
      SubscriptionPlan purchasedPlan,
      String providerSubscriptionId) {
    this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
    this.subscriptionId = subscriptionId;
    this.provider = Objects.requireNonNull(provider, "provider");
    this.eventOrigin = Objects.requireNonNull(eventOrigin, "eventOrigin");
    this.providerEventId = normalizeProviderEventId(eventOrigin, providerEventId);
    this.providerTransactionId =
        ProviderIdentifier.optional(providerTransactionId, "provider transaction id");
    this.eventFingerprint = SubscriptionEventFingerprint.requireValid(eventFingerprint);
    this.eventType = Objects.requireNonNull(eventType, "eventType");
    this.status = Objects.requireNonNull(status, "status");
    this.amount = SubscriptionMoney.normalize(amount);
    this.currency = normalizeCurrency(currency);
    requireAmountCurrencyPair(this.amount, this.currency);
    this.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt");
    this.recordedAt = Objects.requireNonNull(recordedAt, "recordedAt");
    this.originalTransactionId = originalTransactionId;
    this.originalProviderTransactionId =
        ProviderIdentifier.optional(
            originalProviderTransactionId, "original provider transaction id");
    this.coverageStartAt = coverageStartAt;
    this.coverageEndAt = coverageEndAt;
    this.purchasedPlan = purchasedPlan;
    this.providerSubscriptionId =
        ProviderIdentifier.optional(providerSubscriptionId, "provider subscription id");
    requireSubscriptionWhenNeeded();
  }

  public boolean sameFingerprint(String fingerprint) {
    return eventFingerprint.equals(fingerprint);
  }

  private void requireSubscriptionWhenNeeded() {
    if (subscriptionId != null) {
      return;
    }
    if (eventType == SubscriptionEventType.PURCHASE_FAILED
        || status == SubscriptionTransactionStatus.FAILED
        || status == SubscriptionTransactionStatus.IGNORED) {
      return;
    }
    throw new IllegalArgumentException("subscription id is required for this history entry");
  }

  private static String normalizeProviderEventId(
      SubscriptionEventOrigin origin, String providerEventId) {
    if (origin == SubscriptionEventOrigin.INTERNAL) {
      if (providerEventId != null) {
        throw new IllegalArgumentException(
            "internal history must not fabricate a provider event id");
      }
      return null;
    }
    return ProviderIdentifier.require(providerEventId, "provider event id");
  }

  private static String normalizeCurrency(String currency) {
    if (currency == null) {
      return null;
    }
    if (!CURRENCY.matcher(currency).matches()) {
      throw new IllegalArgumentException("currency must be three uppercase letters");
    }
    return currency;
  }

  private static void requireAmountCurrencyPair(BigDecimal amount, String currency) {
    if ((amount == null) != (currency == null)) {
      throw new IllegalArgumentException(
          "amount and currency must both be present or both be absent");
    }
  }
}
