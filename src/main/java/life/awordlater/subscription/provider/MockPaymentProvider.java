package life.awordlater.subscription.provider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import life.awordlater.subscription.model.MockBillingCalendar;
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
  private final AtomicInteger eventSequence = new AtomicInteger();

  public MockPaymentProvider(Clock clock) {
    this.clock = clock;
  }

  @Override
  public SubscriptionProvider provider() {
    return SubscriptionProvider.MOCK;
  }

  @Override
  public VerifiedPaymentEvent purchase(PurchaseRequest request) {
    return charges.computeIfAbsent(
        chargeKey(request),
        ignored -> {
          chargeCount.incrementAndGet();
          Instant occurredAt = clock.instant();
          Instant periodEnd =
              request.plan() == SubscriptionPlan.LIFETIME
                  ? null
                  : MockBillingCalendar.firstPeriodEnd(request.plan(), occurredAt);
          Instant periodStart = request.plan() == SubscriptionPlan.LIFETIME ? null : occurredAt;
          return event(
              "purchase-" + request.requestId(),
              "sub-" + request.requestId(),
              "txn-" + request.requestId(),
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
  public VerifiedPaymentEvent failPurchase(PurchaseRequest request) {
    Instant occurredAt = clock.instant();
    return event(
        "purchase-failed-" + request.requestId(),
        "sub-" + request.requestId(),
        "txn-failed-" + request.requestId(),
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
        eventId -> {
          Instant occurredAt = clock.instant();
          return event(
              eventId,
              providerSubscriptionId,
              "txn-" + eventId,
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
      Instant periodEnd) {
    Instant occurredAt = clock.instant();
    return event(
        nextEventId("renew-failed"),
        providerSubscriptionId,
        nextEventId("txn-renew-failed"),
        null,
        SubscriptionEventType.RENEWAL_FAILED,
        plan,
        occurredAt,
        periodStart,
        periodEnd,
        null,
        null);
  }

  @Override
  public VerifiedPaymentEvent refundFull(
      String providerSubscriptionId, String originalTransactionId) {
    return notifications.computeIfAbsent(
        "refund-full-" + originalTransactionId,
        eventId -> {
          Instant occurredAt = clock.instant();
          return event(
              eventId,
              providerSubscriptionId,
              "txn-" + eventId,
              originalTransactionId,
              SubscriptionEventType.REFUND_FULL,
              null,
              occurredAt,
              null,
              null,
              null,
              null);
        });
  }

  @Override
  public VerifiedPaymentEvent refundPartial(
      String providerSubscriptionId, String originalTransactionId, String amount) {
    Instant occurredAt = clock.instant();
    return event(
        nextEventId("refund-partial"),
        providerSubscriptionId,
        nextEventId("txn-refund-partial"),
        originalTransactionId,
        SubscriptionEventType.REFUND_PARTIAL,
        null,
        occurredAt,
        null,
        null,
        new BigDecimal(amount),
        CURRENCY);
  }

  @Override
  public VerifiedPaymentEvent revoke(String providerSubscriptionId) {
    return notifications.computeIfAbsent(
        "revoke-" + providerSubscriptionId,
        eventId -> {
          Instant occurredAt = clock.instant();
          return event(
              eventId,
              providerSubscriptionId,
              "txn-" + eventId,
              null,
              SubscriptionEventType.REVOKED,
              null,
              occurredAt,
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

  private String nextEventId(String prefix) {
    return prefix + "-" + eventSequence.incrementAndGet();
  }

  private static String chargeKey(PurchaseRequest request) {
    return request.ownerId() + ":" + request.requestId();
  }

  private static BigDecimal amount(SubscriptionPlan plan) {
    return switch (plan) {
      case MONTHLY -> MONTHLY_AMOUNT;
      case YEARLY -> YEARLY_AMOUNT;
      case LIFETIME -> LIFETIME_AMOUNT;
    };
  }
}
