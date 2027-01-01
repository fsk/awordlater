package life.awordlater.ai.dto.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record DictionaryReportRequest(
    @NotNull @Min(1) Integer version,
    @NotBlank String category,
    @Size(max = 500) String description) {}
