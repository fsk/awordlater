package life.awordlater.usage.dto.response;

import java.time.LocalDate;

public record UsageResponse(
    boolean premium, LocalDate day, String zone, UsageCountsResponse used) {}
