package life.awordlater.subscription.config;

import life.awordlater.shared.configuration.properties.UsageProperties;
import org.springframework.stereotype.Component;

@Component
class FreeQuotaAlignmentValidator {

  FreeQuotaAlignmentValidator(UsageProperties usage, MembershipProperties membership) {
    if (usage.dailyLimit() != membership.freeDailyWordAdditions()
        || usage.dailyLimit() != membership.freeDailyScheduledQuestions()) {
      throw new IllegalStateException(
          "legacy usage daily-limit must match membership free daily quotas until Phase 8.5");
    }
  }
}
