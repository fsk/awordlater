package life.awordlater.word.dto.response;

import java.util.UUID;

public record DuplicateWordResponse(String code, UUID wordId, boolean deleted) {}
