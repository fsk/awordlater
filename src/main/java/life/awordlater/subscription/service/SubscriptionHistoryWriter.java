package life.awordlater.subscription.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.subscription.entity.SubscriptionTransactionEntity;
import life.awordlater.subscription.model.SubscriptionEventFingerprint;
import life.awordlater.subscription.model.SubscriptionEventOrigin;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionTransactionStatus;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import life.awordlater.subscription.repository.SubscriptionTransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class SubscriptionHistoryWriter {

  private final SubscriptionTransactionRepository transactions;

  SubscriptionTransactionEntity provider(
      UUID ownerId,
      UUID subscriptionId,
      VerifiedPaymentEvent event,
      SubscriptionTransactionStatus status,
      Instant recordedAt,
      UUID originalTransactionId) {
    return transactions.save(
        SubscriptionTransactionEntity.builder()
            .ownerId(ownerId)
            .subscriptionId(subscriptionId)
            .provider(event.provider())
            .providerEventId(event.providerEventId())
            .providerTransactionId(event.providerTransactionId())
            .eventFingerprint(event.fingerprint())
            .eventOrigin(SubscriptionEventOrigin.PROVIDER)
            .eventType(event.eventType())
            .status(status)
            .amount(event.amount())
            .currency(event.currency())
            .occurredAt(event.occurredAt())
            .recordedAt(recordedAt)
            .originalTransactionId(originalTransactionId)
            .originalProviderTransactionId(event.originalProviderTransactionId())
            .coverageStartAt(coverageStart(event))
            .coverageEndAt(event.periodEnd())
            .purchasedPlan(event.plan())
            .providerSubscriptionId(event.providerSubscriptionId())
            .build());
  }

  SubscriptionTransactionEntity internal(
      UUID ownerId,
      UUID subscriptionId,
      SubscriptionProvider provider,
      SubscriptionEventType eventType,
      SubscriptionPlan plan,
      Instant occurredAt,
      Instant recordedAt) {
    String fingerprint =
        SubscriptionEventFingerprint.sha256(
            provider,
            null,
            subscriptionId == null ? null : subscriptionId.toString(),
            eventType.name(),
            eventType,
            plan,
            occurredAt,
            null,
            null,
            null,
            null);
    return transactions.save(
        SubscriptionTransactionEntity.builder()
            .ownerId(ownerId)
            .subscriptionId(subscriptionId)
            .provider(provider)
            .eventFingerprint(fingerprint)
            .eventOrigin(SubscriptionEventOrigin.INTERNAL)
            .eventType(eventType)
            .status(SubscriptionTransactionStatus.APPLIED)
            .occurredAt(occurredAt)
            .recordedAt(recordedAt)
            .build());
  }

  private static Instant coverageStart(VerifiedPaymentEvent event) {
    if (event.eventType() == SubscriptionEventType.LIFETIME_ACTIVATED
        && event.periodStart() == null) {
      return event.occurredAt();
    }
    return event.periodStart();
  }

  SubscriptionTransactionEntity refund(
      UUID ownerId,
      UUID subscriptionId,
      VerifiedPaymentEvent event,
      BigDecimal amount,
      String currency,
      Instant recordedAt,
      UUID originalTransactionId) {
    return transactions.save(
        SubscriptionTransactionEntity.builder()
            .ownerId(ownerId)
            .subscriptionId(subscriptionId)
            .provider(event.provider())
            .providerEventId(event.providerEventId())
            .providerTransactionId(event.providerTransactionId())
            .eventFingerprint(event.fingerprint())
            .eventOrigin(SubscriptionEventOrigin.PROVIDER)
            .eventType(event.eventType())
            .status(SubscriptionTransactionStatus.APPLIED)
            .amount(amount)
            .currency(currency)
            .occurredAt(event.occurredAt())
            .recordedAt(recordedAt)
            .originalTransactionId(originalTransactionId)
            .originalProviderTransactionId(event.originalProviderTransactionId())
            .coverageStartAt(event.periodStart())
            .coverageEndAt(event.periodEnd())
            .purchasedPlan(event.plan())
            .providerSubscriptionId(event.providerSubscriptionId())
            .build());
  }
}
