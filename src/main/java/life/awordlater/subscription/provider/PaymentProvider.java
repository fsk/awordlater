package life.awordlater.subscription.provider;

import java.time.Instant;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.VerifiedPaymentEvent;

public interface PaymentProvider {

  SubscriptionProvider provider();

  VerifiedPaymentEvent purchase(PurchaseRequest request);

  VerifiedPaymentEvent failPurchase(PurchaseRequest request);

  VerifiedPaymentEvent renew(
      String providerSubscriptionId, SubscriptionPlan plan, Instant periodStart, Instant periodEnd);

  VerifiedPaymentEvent failRenewal(
      String providerSubscriptionId, SubscriptionPlan plan, Instant periodStart, Instant periodEnd);

  VerifiedPaymentEvent refundFull(String providerSubscriptionId, String originalTransactionId);

  VerifiedPaymentEvent refundPartial(
      String providerSubscriptionId, String originalTransactionId, String amount);

  VerifiedPaymentEvent revoke(String providerSubscriptionId);
}
