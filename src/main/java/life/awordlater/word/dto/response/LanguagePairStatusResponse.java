package life.awordlater.word.dto.response;

public record LanguagePairStatusResponse(
    String sourceLanguage, String targetLanguage, boolean selectionRequired) {}
