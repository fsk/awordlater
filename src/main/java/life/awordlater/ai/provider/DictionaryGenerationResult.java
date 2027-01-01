package life.awordlater.ai.provider;

import java.util.List;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.VocabularyEntryType;

public record DictionaryGenerationResult(
    GenerationOutcome outcome,
    String displayWord,
    VocabularyEntryType entryType,
    List<DictionaryMeaning> meanings,
    String suggestedWord) {

  public DictionaryGenerationResult {
    meanings = meanings == null ? List.of() : List.copyOf(meanings);
  }

  public static DictionaryGenerationResult generated(
      String displayWord, VocabularyEntryType entryType, List<DictionaryMeaning> meanings) {
    return new DictionaryGenerationResult(
        GenerationOutcome.GENERATED, displayWord, entryType, meanings, null);
  }

  public static DictionaryGenerationResult spelling(String original, String suggested) {
    return new DictionaryGenerationResult(
        GenerationOutcome.SPELLING_SUGGESTION, original, null, List.of(), suggested);
  }

  public static DictionaryGenerationResult unavailable() {
    return new DictionaryGenerationResult(
        GenerationOutcome.PROVIDER_ERROR, null, null, List.of(), null);
  }

  public static DictionaryGenerationResult unsupported() {
    return new DictionaryGenerationResult(
        GenerationOutcome.UNSUPPORTED, null, null, List.of(), null);
  }
}
