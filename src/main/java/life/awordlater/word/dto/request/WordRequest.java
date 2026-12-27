package life.awordlater.word.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record WordRequest(
    @NotBlank @Size(max = 150) String word,
    @NotEmpty @Size(max = 40) List<@NotBlank @Size(max = 300) String> meanings,
    @Size(max = 40) List<@NotBlank @Size(max = 150) String> synonyms,
    @Size(max = 60) String language) {}
