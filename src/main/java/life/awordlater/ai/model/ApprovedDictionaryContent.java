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
    long freshnessToken) {

  public ApprovedDictionaryContent {
    meanings = List.copyOf(meanings);
  }
}
