package life.awordlater.plan.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

public record PlanRequest(
    @NotNull Instant start, @Min(1) @Max(1440) int minutes, @Min(1) @Max(1440) int count) {}
