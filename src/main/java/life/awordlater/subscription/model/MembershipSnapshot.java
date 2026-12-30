package life.awordlater.subscription.model;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public record MembershipSnapshot(
    MembershipTier tier,
    SubscriptionPlan plan,
    Set<Feature> features,
    MembershipLimits limits,
    Instant validUntil) {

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
        requireFreeLimits(limits);
      }
      case PREMIUM -> {
        if (plan == null) {
          throw new IllegalArgumentException("premium membership requires a subscription product");
        }
        if (!features.equals(Feature.PREMIUM_ONLY)) {
          throw new IllegalArgumentException(
              "premium membership must grant every approved premium feature");
        }
        if (plan == SubscriptionPlan.LIFETIME && validUntil != null) {
          throw new IllegalArgumentException(
              "lifetime membership must not fabricate an expiration");
        }
        if (plan != SubscriptionPlan.LIFETIME && validUntil == null) {
          throw new IllegalArgumentException(
              "recurring premium membership requires a validity boundary");
        }
        requirePremiumLimits(limits);
      }
    }
  }

  public static MembershipSnapshot free(MembershipLimits limits) {
    return new MembershipSnapshot(MembershipTier.FREE, null, Set.of(), limits, null);
  }

  public static MembershipSnapshot premium(
      SubscriptionPlan plan, MembershipLimits limits, Instant validUntil) {
    return new MembershipSnapshot(
        MembershipTier.PREMIUM, plan, Feature.PREMIUM_ONLY, limits, validUntil);
  }

  public boolean isPremium() {
    return tier == MembershipTier.PREMIUM;
  }

  public boolean hasFeature(Feature feature) {
    Objects.requireNonNull(feature, "feature");
    return features.contains(feature);
  }

  private static void requireFreeLimits(MembershipLimits limits) {
    if (limits.dailyWordAdditions().isUnlimited()
        || limits.dailyScheduledQuestions().isUnlimited()) {
      throw new IllegalArgumentException("free membership cannot use unlimited usage quotas");
    }
    if (limits.dailyAiGenerations().isUnlimited()
        || limits.dailyAiGenerations().finiteValue() != 0) {
      throw new IllegalArgumentException("free membership cannot grant AI generations");
    }
  }

  private static void requirePremiumLimits(MembershipLimits limits) {
    if (!limits.dailyWordAdditions().isUnlimited()
        || !limits.dailyScheduledQuestions().isUnlimited()
        || !limits.languagePairs().isUnlimited()) {
      throw new IllegalArgumentException(
          "premium membership requires unlimited additions, questions and language pairs");
    }
    if (limits.dailyAiGenerations().isUnlimited()
        || limits.dailyAiGenerations().finiteValue() < 1) {
      throw new IllegalArgumentException("premium membership requires a finite AI quota");
    }
  }
}
