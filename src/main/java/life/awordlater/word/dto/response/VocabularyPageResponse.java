package life.awordlater.word.dto.response;

import java.util.List;

public record VocabularyPageResponse(List<VocabularyWordResponse> items, int limit, int offset) {}
