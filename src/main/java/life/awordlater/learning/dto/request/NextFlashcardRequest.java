package life.awordlater.learning.dto.request;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record NextFlashcardRequest(@NotNull UUID requestId, @NotNull String mode) {}
