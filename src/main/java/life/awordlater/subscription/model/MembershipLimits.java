package life.awordlater.subscription.model;

import java.util.List;
import java.util.Objects;

public record MembershipLimits(
    UsageLimit dailyWordAdditions,
    UsageLimit dailyScheduledQuestions,
    UsageLimit dailyAiGenerations,
    UsageLimit activeDevices,
    UsageLimit languagePairs,
    UsageLimit restrictedApplications,
    List<Integer> allowedChallengeTargets,
    int defaultChallengeTarget) {

  public MembershipLimits {
    Objects.requireNonNull(dailyWordAdditions, "dailyWordAdditions");
    Objects.requireNonNull(dailyScheduledQuestions, "dailyScheduledQuestions");
    Objects.requireNonNull(dailyAiGenerations, "dailyAiGenerations");
    Objects.requireNonNull(activeDevices, "activeDevices");
    Objects.requireNonNull(languagePairs, "languagePairs");
    Objects.requireNonNull(restrictedApplications, "restrictedApplications");
    allowedChallengeTargets = List.copyOf(allowedChallengeTargets);
    if (allowedChallengeTargets.isEmpty()) {
      throw new IllegalArgumentException("allowed challenge targets must not be empty");
    }
    if (allowedChallengeTargets.stream().anyMatch(target -> target == null || target < 1)) {
      throw new IllegalArgumentException("challenge targets must be positive");
    }
    if (!allowedChallengeTargets.contains(defaultChallengeTarget)) {
      throw new IllegalArgumentException("default challenge target must be allowed");
    }
  }
}
