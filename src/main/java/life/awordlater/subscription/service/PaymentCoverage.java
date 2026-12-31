package life.awordlater.subscription.service;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import life.awordlater.subscription.model.SubscriptionPlan;

record PaymentCoverage(
    UUID paymentId, Instant start, Instant end, SubscriptionPlan plan, boolean fullyRefunded) {

  PaymentCoverage {
    Objects.requireNonNull(paymentId, "paymentId");
    Objects.requireNonNull(start, "start");
    Objects.requireNonNull(plan, "plan");
  }

  boolean covers(Instant at) {
    return !at.isBefore(start) && (end == null || at.isBefore(end));
  }

  boolean contiguousWith(PaymentCoverage next) {
    return end != null && next.start.equals(end);
  }
}
