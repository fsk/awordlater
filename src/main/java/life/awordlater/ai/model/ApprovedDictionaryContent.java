package life.awordlater.ai.model;

import java.util.List;
import java.util.UUID;

public record ApprovedDictionaryContent(
    UUID dictionaryEntryId,
    UUID versionId,
    int version,
    String word,
    String sourceLanguage,
    String targetLanguage,
    VocabularyEntryType entryType,
    List<DictionaryMeaning> meanings,
    long freshnessToken,
    ContentOrigin contentOrigin) {

  public ApprovedDictionaryContent {
    meanings = List.copyOf(meanings);
  }

  public boolean servable(boolean mockAllowed) {
    return mockAllowed || contentOrigin == null || !contentOrigin.mock();
  }
}
