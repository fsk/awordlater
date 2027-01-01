package life.awordlater.word.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record VocabularyWordUpdateRequest(
    @NotBlank @Size(max = 150) String word,
    @NotBlank @Size(max = 35) String sourceLanguage,
    @NotBlank @Size(max = 35) String targetLanguage,
    @NotEmpty @Size(max = 40) List<@Valid SenseUpdateRequest> meanings,
    @Size(max = 32) String entryType) {

  public VocabularyWordUpdateRequest(
      String word,
      String sourceLanguage,
      String targetLanguage,
      List<SenseUpdateRequest> meanings) {
    this(word, sourceLanguage, targetLanguage, meanings, null);
  }
}
