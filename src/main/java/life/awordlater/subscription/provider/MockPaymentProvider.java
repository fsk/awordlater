package life.awordlater.subscription.provider;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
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
  private final AtomicInteger purchaseInvocations = new AtomicInteger();
  private final AtomicInteger renewInvocations = new AtomicInteger();
  private volatile Runnable beforeRenew = () -> {};
  private volatile Runnable afterRenew = () -> {};
  private volatile boolean idempotentRenewalReplay = true;

  public MockPaymentProvider(Clock clock) {
    this.clock = clock;
  }

  @Override
  public SubscriptionProvider provider() {
    return SubscriptionProvider.MOCK;
  }

  @Override
  public boolean supportsIdempotentRenewalReplay() {
    return idempotentRenewalReplay;
  }

  public void setIdempotentRenewalReplay(boolean idempotentRenewalReplay) {
    this.idempotentRenewalReplay = idempotentRenewalReplay;
  }

  @Override
  public VerifiedPaymentEvent purchase(
      PurchaseRequest request, UUID reservationId, Instant reservedAt) {
    purchaseInvocations.incrementAndGet();
    String key = reservationId.toString();
    return charges.compute(
        key,
        (ignored, existing) -> {
          Instant occurredAt = reservedAt == null ? clock.instant() : reservedAt;
          Instant periodEnd =
              request.plan() == SubscriptionPlan.LIFETIME
                  ? null
                  : MockBillingCalendar.firstPeriodEnd(request.plan(), occurredAt);
          Instant periodStart = occurredAt;
          VerifiedPaymentEvent created =
              event(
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
          if (existing == null) {
            chargeCount.incrementAndGet();
            return created;
          }
          if (existing.plan() != request.plan()) {
            throw new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT);
          }
          return existing;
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
      Instant periodEnd,
      String paymentAttemptId) {
    renewInvocations.incrementAndGet();
    beforeRenew.run();
    String periodKey = periodEnd == null ? "open" : periodEnd.toString();
    String attemptKey = ProviderIdentifier.require(paymentAttemptId, "payment attempt id");
    VerifiedPaymentEvent event =
        notifications.compute(
            "renew-" + providerSubscriptionId + "-" + periodKey + "-" + attemptKey,
            (ignored, existing) -> {
              Instant occurredAt = periodStart == null ? clock.instant() : periodStart;
              UUID operationId =
                  UUID.nameUUIDFromBytes(
                      ("renew:" + providerSubscriptionId + ":" + periodKey + ":" + attemptKey)
                          .getBytes(StandardCharsets.UTF_8));
              VerifiedPaymentEvent created =
                  event(
                      identifier("rn", operationId),
                      providerSubscriptionId,
                      identifier("rt", operationId),
                      null,
                      SubscriptionEventType.RENEWAL_SUCCEEDED,
                      plan,
                      existing == null ? occurredAt : existing.occurredAt(),
                      periodStart,
                      periodEnd,
                      amount(plan),
                      CURRENCY);
              if (existing == null) {
                return created;
              }
              if (existing.plan() != plan
                  || !java.util.Objects.equals(existing.periodStart(), periodStart)
                  || !java.util.Objects.equals(existing.periodEnd(), periodEnd)) {
                throw new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT);
              }
              return existing;
            });
    afterRenew.run();
    return event;
  }

  public void setRenewalHooks(Runnable before, Runnable after) {
    this.beforeRenew = before == null ? () -> {} : before;
    this.afterRenew = after == null ? () -> {} : after;
  }

  public void clearRenewalHooks() {
    setRenewalHooks(null, null);
    idempotentRenewalReplay = true;
  }

  public int renewInvocations() {
    return renewInvocations.get();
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
    String key = "refund-full-" + originalTransactionId;
    return notifications.compute(
        key,
        (ignored, existing) -> {
          Instant stableOccurredAt = occurredAt == null ? clock.instant() : occurredAt;
          UUID operationId =
              UUID.nameUUIDFromBytes(
                  ("refund-full:" + originalTransactionId).getBytes(StandardCharsets.UTF_8));
          VerifiedPaymentEvent created =
              event(
                  identifier("rff", operationId),
                  providerSubscriptionId,
                  identifier("rftx", operationId),
                  originalTransactionId,
                  SubscriptionEventType.REFUND_FULL,
                  null,
                  existing == null ? stableOccurredAt : existing.occurredAt(),
                  null,
                  null,
                  null,
                  null);
          if (existing == null) {
            return created;
          }
          if (!sameRefundCommand(existing, created)) {
            throw new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT);
          }
          return existing;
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
    BigDecimal parsed = new BigDecimal(amount);
    if (parsed.signum() <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    String key = "refund-partial-" + operationKey;
    return notifications.compute(
        key,
        (ignored, existing) -> {
          Instant stableOccurredAt = occurredAt == null ? clock.instant() : occurredAt;
          UUID operationId =
              UUID.nameUUIDFromBytes(
                  ("refund-partial:" + originalKey + ":" + operationKey)
                      .getBytes(StandardCharsets.UTF_8));
          VerifiedPaymentEvent created =
              event(
                  identifier("rfp", operationId),
                  providerSubscriptionId,
                  identifier("rpt", operationId),
                  originalTransactionId,
                  SubscriptionEventType.REFUND_PARTIAL,
                  null,
                  existing == null ? stableOccurredAt : existing.occurredAt(),
                  null,
                  null,
                  parsed,
                  CURRENCY);
          if (existing == null) {
            return created;
          }
          if (!sameRefundCommand(existing, created)
              || existing.amount() == null
              || existing.amount().compareTo(parsed) != 0) {
            throw new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT);
          }
          return existing;
        });
  }

  @Override
  public VerifiedPaymentEvent revoke(String providerSubscriptionId, Instant occurredAt) {
    return notifications.compute(
        "revoke-" + providerSubscriptionId,
        (ignored, existing) -> {
          Instant stableOccurredAt = occurredAt == null ? clock.instant() : occurredAt;
          UUID operationId =
              UUID.nameUUIDFromBytes(
                  ("revoke:" + providerSubscriptionId).getBytes(StandardCharsets.UTF_8));
          VerifiedPaymentEvent created =
              event(
                  identifier("rv", operationId),
                  providerSubscriptionId,
                  identifier("rvt", operationId),
                  null,
                  SubscriptionEventType.REVOKED,
                  null,
                  existing == null ? stableOccurredAt : existing.occurredAt(),
                  null,
                  null,
                  null,
                  null);
          if (existing == null) {
            return created;
          }
          if (!java.util.Objects.equals(
              existing.providerSubscriptionId(), created.providerSubscriptionId())) {
            throw new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT);
          }
          return existing;
        });
  }

  @Override
  public String fullRefundTransactionId(String originalTransactionId) {
    UUID operationId =
        UUID.nameUUIDFromBytes(
            ("refund-full:" + originalTransactionId).getBytes(StandardCharsets.UTF_8));
    return identifier("rftx", operationId);
  }

  @Override
  public String partialRefundTransactionId(String originalTransactionId, String refundRequestId) {
    String operationKey = ProviderIdentifier.require(refundRequestId, "refund request id");
    String originalKey = originalTransactionId == null ? "missing-original" : originalTransactionId;
    UUID operationId =
        UUID.nameUUIDFromBytes(
            ("refund-partial:" + originalKey + ":" + operationKey)
                .getBytes(StandardCharsets.UTF_8));
    return identifier("rpt", operationId);
  }

  @Override
  public String revokeTransactionId(String providerSubscriptionId) {
    UUID operationId =
        UUID.nameUUIDFromBytes(
            ("revoke:" + providerSubscriptionId).getBytes(StandardCharsets.UTF_8));
    return identifier("rvt", operationId);
  }

  public int chargeCount() {
    return chargeCount.get();
  }

  public int purchaseInvocations() {
    return purchaseInvocations.get();
  }

  private static boolean sameRefundCommand(
      VerifiedPaymentEvent existing, VerifiedPaymentEvent created) {
    return java.util.Objects.equals(
            existing.providerSubscriptionId(), created.providerSubscriptionId())
        && java.util.Objects.equals(
            existing.originalProviderTransactionId(), created.originalProviderTransactionId())
        && existing.eventType() == created.eventType();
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
