package life.awordlater.subscription.provider;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import life.awordlater.subscription.model.MockBillingCalendar;
import life.awordlater.subscription.model.ProviderIdentifier;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "awordlater.payment.mock.enabled", havingValue = "true")
public class MockPaymentProvider implements PaymentProvider {

  static final BigDecimal MONTHLY_AMOUNT = new BigDecimal("9.9900");
  static final BigDecimal YEARLY_AMOUNT = new BigDecimal("79.9900");
  static final BigDecimal LIFETIME_AMOUNT = new BigDecimal("199.9900");
  static final String CURRENCY = "USD";

  private final Clock clock;
  private final Map<String, VerifiedPaymentEvent> charges = new ConcurrentHashMap<>();
  private final Map<String, VerifiedPaymentEvent> notifications = new ConcurrentHashMap<>();
  private final AtomicInteger chargeCount = new AtomicInteger();

  public MockPaymentProvider(Clock clock) {
    this.clock = clock;
  }

  @Override
  public SubscriptionProvider provider() {
    return SubscriptionProvider.MOCK;
  }

  @Override
  public VerifiedPaymentEvent purchase(
      PurchaseRequest request, UUID reservationId, Instant reservedAt) {
    String key = reservationId.toString();
    return charges.computeIfAbsent(
        key,
        ignored -> {
          chargeCount.incrementAndGet();
          Instant occurredAt = reservedAt == null ? clock.instant() : reservedAt;
          Instant periodEnd =
              request.plan() == SubscriptionPlan.LIFETIME
                  ? null
                  : MockBillingCalendar.firstPeriodEnd(request.plan(), occurredAt);
          Instant periodStart = request.plan() == SubscriptionPlan.LIFETIME ? null : occurredAt;
          return event(
              identifier("pe", reservationId),
              identifier("ps", reservationId),
              identifier("pt", reservationId),
              null,
              request.plan() == SubscriptionPlan.LIFETIME
                  ? SubscriptionEventType.LIFETIME_ACTIVATED
                  : SubscriptionEventType.PURCHASE_SUCCEEDED,
              request.plan(),
              occurredAt,
              periodStart,
              periodEnd,
              amount(request.plan()),
              CURRENCY);
        });
  }

  @Override
  public VerifiedPaymentEvent failPurchase(
      PurchaseRequest request, UUID reservationId, Instant reservedAt) {
    Instant occurredAt = reservedAt == null ? clock.instant() : reservedAt;
    return event(
        identifier("pf", reservationId),
        identifier("ps", reservationId),
        identifier("ft", reservationId),
        null,
        SubscriptionEventType.PURCHASE_FAILED,
        request.plan(),
        occurredAt,
        null,
        null,
        amount(request.plan()),
        CURRENCY);
  }

  @Override
  public VerifiedPaymentEvent renew(
      String providerSubscriptionId,
      SubscriptionPlan plan,
      Instant periodStart,
      Instant periodEnd) {
    String periodKey = periodEnd == null ? "open" : periodEnd.toString();
    return notifications.computeIfAbsent(
        "renew-" + providerSubscriptionId + "-" + periodKey,
        ignored -> {
          Instant occurredAt = periodStart == null ? clock.instant() : periodStart;
          UUID operationId =
              UUID.nameUUIDFromBytes(
                  ("renew:" + providerSubscriptionId + ":" + periodKey)
                      .getBytes(StandardCharsets.UTF_8));
          return event(
              identifier("rn", operationId),
              providerSubscriptionId,
              identifier("rt", operationId),
              null,
              SubscriptionEventType.RENEWAL_SUCCEEDED,
              plan,
              occurredAt,
              periodStart,
              periodEnd,
              amount(plan),
              CURRENCY);
        });
  }

  @Override
  public VerifiedPaymentEvent failRenewal(
      String providerSubscriptionId,
      SubscriptionPlan plan,
      Instant periodStart,
      Instant periodEnd,
      Instant occurredAt) {
    String periodKey = periodEnd == null ? "open" : periodEnd.toString();
    UUID operationId =
        UUID.nameUUIDFromBytes(
            ("renew-failed:" + providerSubscriptionId + ":" + periodKey)
                .getBytes(StandardCharsets.UTF_8));
    Instant stableOccurredAt = occurredAt == null ? periodEnd : occurredAt;
    return event(
        identifier("rf", operationId),
        providerSubscriptionId,
        identifier("rft", operationId),
        null,
        SubscriptionEventType.RENEWAL_FAILED,
        plan,
        stableOccurredAt,
        periodStart,
        periodEnd,
        null,
        null);
  }

  @Override
  public VerifiedPaymentEvent refundFull(
      String providerSubscriptionId, String originalTransactionId, Instant occurredAt) {
    return notifications.computeIfAbsent(
        "refund-full-" + originalTransactionId,
        ignored -> {
          Instant stableOccurredAt = occurredAt == null ? clock.instant() : occurredAt;
          UUID operationId =
              UUID.nameUUIDFromBytes(
                  ("refund-full:" + originalTransactionId).getBytes(StandardCharsets.UTF_8));
          return event(
              identifier("rff", operationId),
              providerSubscriptionId,
              identifier("rftx", operationId),
              originalTransactionId,
              SubscriptionEventType.REFUND_FULL,
              null,
              stableOccurredAt,
              null,
              null,
              null,
              null);
        });
  }

  @Override
  public VerifiedPaymentEvent refundPartial(
      String providerSubscriptionId,
      String originalTransactionId,
      String refundRequestId,
      String amount,
      Instant occurredAt) {
    String operationKey = ProviderIdentifier.require(refundRequestId, "refund request id");
    String originalKey = originalTransactionId == null ? "missing-original" : originalTransactionId;
    return notifications.computeIfAbsent(
        "refund-partial-" + originalKey + "-" + operationKey,
        ignored -> {
          Instant stableOccurredAt = occurredAt == null ? clock.instant() : occurredAt;
          UUID operationId =
              UUID.nameUUIDFromBytes(
                  ("refund-partial:" + originalKey + ":" + operationKey)
                      .getBytes(StandardCharsets.UTF_8));
          return event(
              identifier("rfp", operationId),
              providerSubscriptionId,
              identifier("rpt", operationId),
              originalTransactionId,
              SubscriptionEventType.REFUND_PARTIAL,
              null,
              stableOccurredAt,
              null,
              null,
              new BigDecimal(amount),
              CURRENCY);
        });
  }

  @Override
  public VerifiedPaymentEvent revoke(String providerSubscriptionId, Instant occurredAt) {
    return notifications.computeIfAbsent(
        "revoke-" + providerSubscriptionId,
        ignored -> {
          Instant stableOccurredAt = occurredAt == null ? clock.instant() : occurredAt;
          UUID operationId =
              UUID.nameUUIDFromBytes(
                  ("revoke:" + providerSubscriptionId).getBytes(StandardCharsets.UTF_8));
          return event(
              identifier("rv", operationId),
              providerSubscriptionId,
              identifier("rvt", operationId),
              null,
              SubscriptionEventType.REVOKED,
              null,
              stableOccurredAt,
              null,
              null,
              null,
              null);
        });
  }

  public int chargeCount() {
    return chargeCount.get();
  }

  public VerifiedPaymentEvent replay(VerifiedPaymentEvent event) {
    return event;
  }

  public VerifiedPaymentEvent conflict(VerifiedPaymentEvent original) {
    return event(
        original.providerEventId(),
        original.providerSubscriptionId(),
        original.providerTransactionId(),
        original.originalProviderTransactionId(),
        original.eventType(),
        original.plan(),
        original.occurredAt(),
        original.periodStart(),
        original.periodEnd(),
        original.amount() == null
            ? new BigDecimal("1.0000")
            : original.amount().add(BigDecimal.ONE),
        original.currency() == null ? CURRENCY : original.currency());
  }

  private VerifiedPaymentEvent event(
      String eventId,
      String subscriptionId,
      String transactionId,
      String originalTransactionId,
      SubscriptionEventType type,
      SubscriptionPlan plan,
      Instant occurredAt,
      Instant periodStart,
      Instant periodEnd,
      BigDecimal amount,
      String currency) {
    return new VerifiedPaymentEvent(
        SubscriptionProvider.MOCK,
        eventId,
        subscriptionId,
        transactionId,
        originalTransactionId,
        type,
        plan,
        occurredAt,
        periodStart,
        periodEnd,
        amount,
        currency);
  }

  static String identifier(String prefix, UUID operationId) {
    String value = prefix + "-" + operationId;
    if (value.length() > ProviderIdentifier.MAX_LENGTH) {
      throw new IllegalStateException("generated provider identifier exceeds maximum length");
    }
    return value;
  }

  private static BigDecimal amount(SubscriptionPlan plan) {
    return switch (plan) {
      case MONTHLY -> MONTHLY_AMOUNT;
      case YEARLY -> YEARLY_AMOUNT;
      case LIFETIME -> LIFETIME_AMOUNT;
    };
  }
}
