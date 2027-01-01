package life.awordlater.ai.dto.response;

import java.time.LocalDate;

public record AiUsageResponse(
    LocalDate date, String timeZone, int limit, int used, int remaining, int reserved) {}
