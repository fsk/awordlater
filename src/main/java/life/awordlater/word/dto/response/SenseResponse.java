package life.awordlater.word.dto.response;

import java.util.List;
import java.util.UUID;

public record SenseResponse(
    UUID id,
    String meaning,
    List<String> sourceSynonyms,
    List<String> targetSynonyms,
    List<String> sourceAntonyms,
    List<String> targetAntonyms,
    List<ExampleResponse> examples) {}
