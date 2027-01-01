package life.awordlater.ai.model;

import java.util.Objects;

public record DictionaryKey(String normalizedWord, String sourceLanguage, String targetLanguage) {

  public DictionaryKey {
    Objects.requireNonNull(normalizedWord, "normalizedWord");
    Objects.requireNonNull(sourceLanguage, "sourceLanguage");
    Objects.requireNonNull(targetLanguage, "targetLanguage");
  }
}
