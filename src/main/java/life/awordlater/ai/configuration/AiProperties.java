package life.awordlater.ai.configuration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "awordlater.ai")
public record AiProperties(
    boolean enabled,
    @NotBlank String generatorProvider,
    @NotBlank String validatorProvider,
    @NotNull Duration providerTimeout,
    @Min(0) int maxCorrectionAttempts,
    @Min(1) int cacheMaximumSize,
    @NotNull Duration cacheExpiration,
    @NotNull Duration generationLease,
    @NotNull Duration reservationExpiration,
    @NotNull Duration waitingDeadline,
    @NotNull Duration pollingBackoff,
    @Min(1) int operationalAttemptLimit,
    @Min(1) int providerMaxConcurrency,
    @Min(0) int providerQueueCapacity) {}
