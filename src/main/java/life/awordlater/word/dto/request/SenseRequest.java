package life.awordlater.word.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

public record SenseRequest(
    @NotBlank @Size(max = 300) String meaning,
    @Size(max = 40) List<@NotBlank @Size(max = 150) String> sourceSynonyms,
    @Size(max = 40) List<@NotBlank @Size(max = 150) String> targetSynonyms,
    @Size(max = 40) List<@NotBlank @Size(max = 150) String> sourceAntonyms,
    @Size(max = 40) List<@NotBlank @Size(max = 150) String> targetAntonyms,
    @Size(max = 20) List<@Valid ExampleRequest> examples,
    @Size(max = 32) String partOfSpeech) {

  public SenseRequest(
      String meaning,
      List<String> sourceSynonyms,
      List<String> targetSynonyms,
      List<String> sourceAntonyms,
      List<String> targetAntonyms,
      List<ExampleRequest> examples) {
    this(meaning, sourceSynonyms, targetSynonyms, sourceAntonyms, targetAntonyms, examples, null);
  }
}
