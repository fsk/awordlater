package life.awordlater.ai.model;

import java.util.List;

public record DictionaryMeaning(
    String meaning,
    PartOfSpeech partOfSpeech,
    List<String> sourceSynonyms,
    List<String> targetSynonyms,
    List<String> sourceAntonyms,
    List<String> targetAntonyms,
    List<DictionaryExample> examples) {

  public DictionaryMeaning {
    sourceSynonyms = List.copyOf(sourceSynonyms == null ? List.of() : sourceSynonyms);
    targetSynonyms = List.copyOf(targetSynonyms == null ? List.of() : targetSynonyms);
    sourceAntonyms = List.copyOf(sourceAntonyms == null ? List.of() : sourceAntonyms);
    targetAntonyms = List.copyOf(targetAntonyms == null ? List.of() : targetAntonyms);
    examples = List.copyOf(examples == null ? List.of() : examples);
  }
}
