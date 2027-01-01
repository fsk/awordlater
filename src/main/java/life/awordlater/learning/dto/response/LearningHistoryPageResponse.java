package life.awordlater.learning.dto.response;

import java.util.List;

public record LearningHistoryPageResponse(
    List<LearningHistoryItemResponse> items, int limit, int offset) {}
