package life.awordlater.subscription.config;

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
    @Min(0) int freeDailyAiGenerations,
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
    @Min(1) int lifetimeOfflineDays) {}
