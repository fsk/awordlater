package life.awordlater.subscription.model;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

public record MembershipSnapshot(
    MembershipTier tier,
    SubscriptionPlan plan,
    Set<Feature> features,
    MembershipLimits limits,
    Instant validUntil) {

  private static final Set<Feature> PREMIUM_FEATURES = Set.copyOf(EnumSet.allOf(Feature.class));

  public MembershipSnapshot {
    Objects.requireNonNull(tier, "tier");
    Objects.requireNonNull(limits, "limits");
    features = Set.copyOf(features);
    switch (tier) {
      case FREE -> {
        if (plan != null) {
          throw new IllegalArgumentException("free membership must not carry a paid product");
        }
        if (!features.isEmpty()) {
          throw new IllegalArgumentException("free membership must not grant premium features");
        }
        if (validUntil != null) {
          throw new IllegalArgumentException("free membership must not carry a validity boundary");
        }
      }
      case PREMIUM -> {
        if (plan == null) {
          throw new IllegalArgumentException("premium membership requires a subscription product");
        }
        if (!features.equals(PREMIUM_FEATURES)) {
          throw new IllegalArgumentException("premium membership must grant every premium feature");
        }
        if (plan == SubscriptionPlan.LIFETIME && validUntil != null) {
          throw new IllegalArgumentException(
              "lifetime membership must not fabricate an expiration");
        }
        if (plan != SubscriptionPlan.LIFETIME && validUntil == null) {
          throw new IllegalArgumentException(
              "recurring premium membership requires a validity boundary");
        }
      }
    }
  }

  public static MembershipSnapshot free(MembershipLimits limits) {
    return new MembershipSnapshot(MembershipTier.FREE, null, Set.of(), limits, null);
  }

  public static MembershipSnapshot premium(
      SubscriptionPlan plan, MembershipLimits limits, Instant validUntil) {
    return new MembershipSnapshot(
        MembershipTier.PREMIUM, plan, PREMIUM_FEATURES, limits, validUntil);
  }

  public boolean isPremium() {
    return tier == MembershipTier.PREMIUM;
  }

  public boolean hasFeature(Feature feature) {
    Objects.requireNonNull(feature, "feature");
    return features.contains(feature);
  }
}
