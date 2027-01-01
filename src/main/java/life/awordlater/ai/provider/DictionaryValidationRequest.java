package life.awordlater.ai.provider;

import java.util.List;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.VocabularyEntryType;

public record DictionaryValidationRequest(
    String word,
    String sourceLanguage,
    String targetLanguage,
    VocabularyEntryType entryType,
    List<DictionaryMeaning> meanings) {

  public DictionaryValidationRequest {
    meanings = List.copyOf(meanings);
  }
}
