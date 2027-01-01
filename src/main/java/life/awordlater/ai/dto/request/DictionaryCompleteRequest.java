package life.awordlater.ai.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DictionaryCompleteRequest(
    @NotBlank @Size(max = 150) String word,
    @NotBlank @Size(max = 35) String sourceLanguage,
    @NotBlank @Size(max = 35) String targetLanguage,
    Boolean confirmSpelling,
    @Size(max = 150) String confirmedWord) {}
