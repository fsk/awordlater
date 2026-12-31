package life.awordlater.word.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ExampleRequest(
    @NotBlank @Size(max = 500) String sentence, @Size(max = 500) String translation) {}
