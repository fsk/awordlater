package life.awordlater.word.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LanguagePairRetainRequest(
    @NotBlank @Size(max = 35) String sourceLanguage,
    @NotBlank @Size(max = 35) String targetLanguage) {}
