package life.awordlater.learning.dto.response;

import java.time.Instant;
import java.util.UUID;

public record AssessmentResponse(
    UUID interactionId,
    UUID wordId,
    String result,
    int rememberedCount,
    int notRememberedCount,
    boolean learned,
    boolean learnedSuggested,
    Instant nextReviewAt,
    String purpose) {}
