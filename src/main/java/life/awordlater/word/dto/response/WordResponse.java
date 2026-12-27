package life.awordlater.word.dto.response;

import java.util.UUID;

public record WordResponse(UUID id, WordContentResponse content) {}
