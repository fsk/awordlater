package life.awordlater.subscription.service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import life.awordlater.subscription.model.ProviderIdentifier;

final class RenewalPaymentAttempt {

  private RenewalPaymentAttempt() {}

  static String identity(
      String providerSubscriptionId, Instant periodEnd, int fullyRefundedPaymentCount) {
    if (fullyRefundedPaymentCount < 0) {
      throw new IllegalArgumentException("fully refunded payment count must not be negative");
    }
    String subscriptionId =
        ProviderIdentifier.require(providerSubscriptionId, "provider subscription id");
    String periodKey = periodEnd == null ? "open" : periodEnd.toString();
    UUID operationId =
        UUID.nameUUIDFromBytes(
            ("renew-attempt:" + subscriptionId + ":" + periodKey + ":" + fullyRefundedPaymentCount)
                .getBytes(StandardCharsets.UTF_8));
    String identity = "ra-" + operationId;
    if (identity.length() > ProviderIdentifier.MAX_LENGTH) {
      throw new IllegalStateException("renewal payment attempt identity exceeds maximum length");
    }
    return identity;
  }

  static boolean sameAttempt(String left, String right) {
    return Objects.equals(left, right);
  }
}
