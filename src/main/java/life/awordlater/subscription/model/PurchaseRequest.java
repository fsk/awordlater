package life.awordlater.subscription.model;

import java.util.Objects;
import java.util.UUID;

public record PurchaseRequest(UUID ownerId, String requestId, SubscriptionPlan plan) {

  public PurchaseRequest {
    Objects.requireNonNull(ownerId, "ownerId");
    requestId = ProviderIdentifier.require(requestId, "purchase request id");
    Objects.requireNonNull(plan, "plan");
  }

  public String fingerprint() {
    return SubscriptionEventFingerprint.sha256(
        SubscriptionProvider.MOCK,
        requestId,
        ownerId.toString(),
        plan.name(),
        SubscriptionEventType.PURCHASE_SUCCEEDED,
        plan,
        java.time.Instant.EPOCH,
        null,
        null,
        null,
        null);
  }
}
