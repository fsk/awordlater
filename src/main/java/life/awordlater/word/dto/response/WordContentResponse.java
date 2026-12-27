package life.awordlater.word.dto.response;

import java.util.List;

public record WordContentResponse(
    String word, List<String> meanings, List<String> synonyms, String language) {}
