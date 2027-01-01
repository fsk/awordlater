package life.awordlater.learning.dto.request;

import jakarta.validation.constraints.NotNull;

public record LearnedStateRequest(@NotNull Boolean learned) {}
