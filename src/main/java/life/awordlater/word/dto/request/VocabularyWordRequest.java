package life.awordlater.word.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record VocabularyWordRequest(
    @NotBlank @Size(max = 150) String word,
    @NotBlank @Size(max = 35) String sourceLanguage,
    @NotBlank @Size(max = 35) String targetLanguage,
    @NotEmpty @Size(max = 40) List<@Valid SenseRequest> meanings,
    @Size(max = 32) String entryType,
    UUID sourceDictionaryVersionId) {

  public VocabularyWordRequest(
      String word, String sourceLanguage, String targetLanguage, List<SenseRequest> meanings) {
    this(word, sourceLanguage, targetLanguage, meanings, null, null);
  }
}
