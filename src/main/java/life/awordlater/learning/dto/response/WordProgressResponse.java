package life.awordlater.learning.dto.response;

import java.time.Instant;
import java.util.UUID;

public record WordProgressResponse(
    UUID wordId,
    boolean learned,
    boolean learnedSuggested,
    int recallLevel,
    int rememberedCount,
    int notRememberedCount,
    Instant lastStudiedAt,
    String lastOutcome,
    Instant nextReviewAt) {}
