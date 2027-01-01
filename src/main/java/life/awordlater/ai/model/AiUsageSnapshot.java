package life.awordlater.ai.model;

import java.time.LocalDate;

public record AiUsageSnapshot(
    LocalDate date, String timeZone, int limit, int used, int remaining, int reserved) {}
