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
    List<ExampleResponse> examples,
    String partOfSpeech) {

  public SenseResponse(
      UUID id,
      String meaning,
      List<String> sourceSynonyms,
      List<String> targetSynonyms,
      List<String> sourceAntonyms,
      List<String> targetAntonyms,
      List<ExampleResponse> examples) {
    this(
        id,
        meaning,
        sourceSynonyms,
        targetSynonyms,
        sourceAntonyms,
        targetAntonyms,
        examples,
        null);
  }
}
