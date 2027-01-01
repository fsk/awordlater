package life.awordlater.learning.dto.response;

import java.time.Instant;
import java.util.List;

public record LearningProgressResponse(
    int activeVocabulary,
    int learnedVocabulary,
    int remainingStudy,
    int rememberedCount,
    int notRememberedCount,
    Integer dueReviewCount,
    Instant lastStudiedAt,
    List<String> availableModes) {}
