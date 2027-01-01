package life.awordlater.learning.dto.request;

import jakarta.validation.constraints.NotBlank;

public record AssessmentRequest(@NotBlank String result) {}
