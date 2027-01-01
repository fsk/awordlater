package life.awordlater.word.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record VocabularyWordResponse(
    UUID id,
    String word,
    String sourceLanguage,
    String targetLanguage,
    List<SenseResponse> meanings,
    Instant deletedAt,
    String entryType,
    boolean learned) {

  public VocabularyWordResponse(
      UUID id,
      String word,
      String sourceLanguage,
      String targetLanguage,
      List<SenseResponse> meanings,
      Instant deletedAt) {
    this(id, word, sourceLanguage, targetLanguage, meanings, deletedAt, null, false);
  }
}
