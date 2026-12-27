package life.awordlater.shared.configuration.properties;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "awordlater.plan")
public record PlanProperties(
    @Min(1) int maxMinutes, @NotNull Duration startGrace, @NotNull Duration startHorizon) {}
