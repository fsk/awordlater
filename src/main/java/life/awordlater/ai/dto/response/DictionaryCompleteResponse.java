package life.awordlater.ai.dto.response;

import java.util.List;
import java.util.UUID;

public record DictionaryCompleteResponse(
    String status,
    UUID dictionaryEntryId,
    Integer version,
    String word,
    String originalWord,
    String suggestedWord,
    String sourceLanguage,
    String targetLanguage,
    String entryType,
    List<DictionaryMeaningResponse> meanings,
    DictionaryQuotaResponse quota) {}
