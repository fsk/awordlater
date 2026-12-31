package life.awordlater.subscription.model;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

public record RenewalCommand(
    UUID ownerId,
    String commandId,
    Instant expectedPeriodStart,
    Instant expectedPeriodEnd,
    SubscriptionPlan plan) {

  public RenewalCommand {
    Objects.requireNonNull(ownerId, "ownerId");
    commandId = ProviderIdentifier.require(commandId, "renewal command id");
    Objects.requireNonNull(expectedPeriodStart, "expectedPeriodStart");
    Objects.requireNonNull(expectedPeriodEnd, "expectedPeriodEnd");
    Objects.requireNonNull(plan, "plan");
    if (plan == SubscriptionPlan.LIFETIME) {
      throw new IllegalArgumentException("lifetime subscriptions cannot renew");
    }
    if (!expectedPeriodEnd.isAfter(expectedPeriodStart)) {
      throw new IllegalArgumentException("renewal period must be positive");
    }
  }

  public String fingerprint() {
    String payload =
        ownerId
            + "|"
            + commandId
            + "|"
            + expectedPeriodStart
            + "|"
            + expectedPeriodEnd
            + "|"
            + plan.name();
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is required", exception);
    }
  }
}
