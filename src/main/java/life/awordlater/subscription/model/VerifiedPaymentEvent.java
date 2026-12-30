package life.awordlater.subscription.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public record VerifiedPaymentEvent(
    SubscriptionProvider provider,
    String providerEventId,
    String providerSubscriptionId,
    String providerTransactionId,
    String originalProviderTransactionId,
    SubscriptionEventType eventType,
    SubscriptionPlan plan,
    Instant occurredAt,
    Instant periodStart,
    Instant periodEnd,
    BigDecimal amount,
    String currency) {

  public VerifiedPaymentEvent {
    Objects.requireNonNull(provider, "provider");
    providerEventId = ProviderIdentifier.require(providerEventId, "provider event id");
    providerSubscriptionId =
        ProviderIdentifier.optional(providerSubscriptionId, "provider subscription id");
    providerTransactionId =
        ProviderIdentifier.optional(providerTransactionId, "provider transaction id");
    originalProviderTransactionId =
        ProviderIdentifier.optional(
            originalProviderTransactionId, "original provider transaction id");
    Objects.requireNonNull(eventType, "eventType");
    Objects.requireNonNull(occurredAt, "occurredAt");
    amount = SubscriptionMoney.normalize(amount);
    if ((amount == null) != (currency == null)) {
      throw new IllegalArgumentException(
          "amount and currency must both be present or both be absent");
    }
  }

  public String fingerprint() {
    return SubscriptionEventFingerprint.sha256(
        provider,
        providerEventId,
        providerSubscriptionId,
        providerTransactionId,
        eventType,
        plan,
        occurredAt,
        periodStart,
        periodEnd,
        amount,
        currency);
  }
}
