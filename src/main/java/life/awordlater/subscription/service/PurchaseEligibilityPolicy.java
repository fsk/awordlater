package life.awordlater.subscription.service;

import java.time.Instant;
import java.util.Objects;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.SubscriptionPlan;

final class PurchaseEligibilityPolicy {

  private PurchaseEligibilityPolicy() {}

  static boolean allows(SubscriptionEntity occupying, SubscriptionPlan requested, Instant at) {
    Objects.requireNonNull(requested, "requested");
    Objects.requireNonNull(at, "at");
    if (occupying == null || !occupying.occupiesEntitlementSlot() || occupying.isExpiredAt(at)) {
      return true;
    }
    if (occupying.isLifetime()) {
      return false;
    }
    return requested == SubscriptionPlan.LIFETIME;
  }
}
