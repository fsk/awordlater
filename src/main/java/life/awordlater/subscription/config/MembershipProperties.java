package life.awordlater.subscription.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "awordlater.membership")
public record MembershipProperties(
    @Min(1) int freeDailyWordAdditions,
    @Min(1) int freeDailyScheduledQuestions,
    @Min(1) int premiumDailyAiGenerations,
    @Min(1) int freeActiveDevices,
    @Min(1) int premiumActiveDevices,
    @Min(1) int freeLanguagePairs,
    @Min(1) int freeRestrictedApplications,
    @Min(1) int premiumRestrictedApplications,
    @Min(1) int defaultChallengeTarget,
    @NotEmpty List<Integer> freeChallengeTargets,
    @NotEmpty List<Integer> premiumChallengeTargets,
    @Min(1) int monthlyOfflineDays,
    @Min(1) int yearlyOfflineDays,
    @Min(1) int lifetimeOfflineDays) {

  @AssertTrue(message = "free challenge target must be 10")
  boolean isApprovedFreeChallengeConfiguration() {
    return defaultChallengeTarget == 10 && List.of(10).equals(freeChallengeTargets);
  }

  @AssertTrue(message = "premium challenge targets must be 5, 10, 15, 20 and 30")
  boolean isApprovedPremiumChallengeConfiguration() {
    return List.of(5, 10, 15, 20, 30).equals(premiumChallengeTargets)
        && premiumChallengeTargets.contains(defaultChallengeTarget);
  }

  @AssertTrue(message = "challenge targets must be positive")
  boolean isPositiveChallengeTargets() {
    return freeChallengeTargets.stream().allMatch(target -> target != null && target > 0)
        && premiumChallengeTargets.stream().allMatch(target -> target != null && target > 0);
  }
}
