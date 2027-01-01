package life.awordlater.ai.dto.response;

import java.util.List;

public record DictionaryMeaningResponse(
    String meaning,
    String partOfSpeech,
    List<String> sourceSynonyms,
    List<String> targetSynonyms,
    List<String> sourceAntonyms,
    List<String> targetAntonyms,
    List<DictionaryExampleResponse> examples) {}
