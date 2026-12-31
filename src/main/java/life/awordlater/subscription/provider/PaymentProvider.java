package life.awordlater.subscription.provider;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.VerifiedPaymentEvent;

public interface PaymentProvider {

  SubscriptionProvider provider();

  VerifiedPaymentEvent purchase(PurchaseRequest request, UUID reservationId, Instant reservedAt);

  VerifiedPaymentEvent failPurchase(
      PurchaseRequest request, UUID reservationId, Instant reservedAt);

  VerifiedPaymentEvent renew(
      String providerSubscriptionId,
      SubscriptionPlan plan,
      Instant periodStart,
      Instant periodEnd,
      String paymentAttemptId);

  default boolean supportsIdempotentRenewalReplay() {
    return false;
  }

  VerifiedPaymentEvent failRenewal(
      String providerSubscriptionId,
      SubscriptionPlan plan,
      Instant periodStart,
      Instant periodEnd,
      Instant occurredAt);

  VerifiedPaymentEvent refundFull(
      String providerSubscriptionId, String originalTransactionId, Instant occurredAt);

  VerifiedPaymentEvent refundPartial(
      String providerSubscriptionId,
      String originalTransactionId,
      String refundRequestId,
      String amount,
      Instant occurredAt);

  VerifiedPaymentEvent revoke(String providerSubscriptionId, Instant occurredAt);

  String fullRefundTransactionId(String originalTransactionId);

  String partialRefundTransactionId(String originalTransactionId, String refundRequestId);

  String revokeTransactionId(String providerSubscriptionId);
}
