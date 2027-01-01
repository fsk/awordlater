package life.awordlater.learning.dto.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record LearningHistoryItemResponse(
    UUID id,
    UUID wordId,
    UUID interactionId,
    String mode,
    String outcome,
    String outcomeSource,
    Instant occurredAt,
    LocalDate localDate) {}
