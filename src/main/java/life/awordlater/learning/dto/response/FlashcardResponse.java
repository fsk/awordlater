package life.awordlater.learning.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.word.dto.response.SenseResponse;

public record FlashcardResponse(
    String status,
    String reason,
    UUID interactionId,
    UUID wordId,
    String mode,
    String word,
    String sourceLanguage,
    String targetLanguage,
    String entryType,
    List<SenseResponse> meanings,
    Instant nextReviewAt,
    String purpose) {}
