package life.awordlater.subscription.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import life.awordlater.subscription.config.MembershipProperties;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.MembershipLimits;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionStatus;
import life.awordlater.subscription.model.UsageLimit;
import org.springframework.stereotype.Component;

@Component
public class MembershipPolicy {

  private final MembershipLimits freeLimits;
  private final MembershipLimits premiumLimits;
  private final MembershipProperties properties;

  public MembershipPolicy(MembershipProperties properties) {
    this.properties = properties;
    this.freeLimits =
        new MembershipLimits(
            UsageLimit.limited(properties.freeDailyWordAdditions()),
            UsageLimit.limited(properties.freeDailyScheduledQuestions()),
            UsageLimit.limited(properties.freeDailyAiGenerations()),
            UsageLimit.limited(properties.freeActiveDevices()),
            UsageLimit.limited(properties.freeLanguagePairs()),
            UsageLimit.limited(properties.freeRestrictedApplications()),
            List.copyOf(properties.freeChallengeTargets()),
            properties.defaultChallengeTarget());
    this.premiumLimits =
        new MembershipLimits(
            UsageLimit.unlimited(),
            UsageLimit.unlimited(),
            UsageLimit.limited(properties.premiumDailyAiGenerations()),
            UsageLimit.limited(properties.premiumActiveDevices()),
            UsageLimit.unlimited(),
            UsageLimit.limited(properties.premiumRestrictedApplications()),
            List.copyOf(properties.premiumChallengeTargets()),
            properties.defaultChallengeTarget());
  }

  public MembershipSnapshot freeSnapshot() {
    return MembershipSnapshot.free(freeLimits);
  }

  public MembershipSnapshot premiumSnapshot(SubscriptionEntity subscription) {
    return MembershipSnapshot.premium(
        subscription.getPlan(), premiumLimits, validUntil(subscription));
  }

  public Duration offlineAuthorizationCap(SubscriptionPlan plan) {
    return switch (plan) {
      case MONTHLY -> Duration.ofDays(properties.monthlyOfflineDays());
      case YEARLY -> Duration.ofDays(properties.yearlyOfflineDays());
      case LIFETIME -> Duration.ofDays(properties.lifetimeOfflineDays());
    };
  }

  private static Instant validUntil(SubscriptionEntity subscription) {
    if (subscription.isLifetime()) {
      return null;
    }
    if (subscription.getStatus() == SubscriptionStatus.GRACE_PERIOD) {
      return subscription.getGracePeriodUntil();
    }
    return subscription.getExpiresAt();
  }
}
