package life.awordlater.ai.provider;

public record DictionaryGenerationRequest(
    String word,
    String normalizedWord,
    String sourceLanguage,
    String targetLanguage,
    String correctionFeedback) {}
