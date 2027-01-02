package life.awordlater.word;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import life.awordlater.word.dto.request.SenseRequest;
import life.awordlater.word.dto.request.SenseUpdateRequest;
import life.awordlater.word.dto.request.VocabularyWordRequest;
import life.awordlater.word.dto.request.VocabularyWordUpdateRequest;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.entity.WordSenseEntity;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.repository.WordSenseRepository;

public final class VocabularyFixtures {

  private VocabularyFixtures() {}

  public static VocabularyWordRequest word(String value) {
    return word(value, "meaning");
  }

  public static VocabularyWordRequest word(String value, String meaning) {
    return new VocabularyWordRequest(
        value,
        "en",
        "tr",
        List.of(new SenseRequest(meaning, List.of(), List.of(), List.of(), List.of(), List.of())));
  }

  public static VocabularyWordUpdateRequest update(String value, String meaning) {
    return new VocabularyWordUpdateRequest(
        value,
        "en",
        "tr",
        List.of(
            new SenseUpdateRequest(
                null, meaning, List.of(), List.of(), List.of(), List.of(), List.of())));
  }

  public static Map<String, Object> payload(String word, String meaning) {
    return Map.of(
        "word",
        word,
        "sourceLanguage",
        "en",
        "targetLanguage",
        "tr",
        "meanings",
        List.of(Map.of("meaning", meaning)));
  }

  public static WordEntity persist(
      WordRepository words, WordSenseRepository senses, UUID ownerId, String word, String meaning) {
    WordEntity created = WordEntity.create(ownerId, word, word.toLowerCase(), "en", "tr");
    created.touchEligibility(java.time.Instant.now(), 1L);
    WordEntity entity = words.saveAndFlush(created);
    senses.save(WordSenseEntity.create(entity.getId(), meaning, 0));
    return entity;
  }
}
