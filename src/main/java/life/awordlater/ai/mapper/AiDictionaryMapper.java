package life.awordlater.ai.mapper;

import life.awordlater.ai.dto.response.AiUsageResponse;
import life.awordlater.ai.dto.response.DictionaryCompleteResponse;
import life.awordlater.ai.dto.response.DictionaryExampleResponse;
import life.awordlater.ai.dto.response.DictionaryMeaningResponse;
import life.awordlater.ai.dto.response.DictionaryQuotaResponse;
import life.awordlater.ai.model.AiUsageSnapshot;
import life.awordlater.ai.model.ApprovedDictionaryContent;
import life.awordlater.ai.model.DictionaryExample;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.shared.mapper.CentralMapperConfig;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface AiDictionaryMapper {

  DictionaryExampleResponse toExample(DictionaryExample example);

  @Mapping(target = "partOfSpeech", expression = "java(meaning.partOfSpeech().name())")
  DictionaryMeaningResponse toMeaning(DictionaryMeaning meaning);

  default DictionaryCompleteResponse toCompleted(
      ApprovedDictionaryContent content, AiUsageSnapshot usage) {
    return new DictionaryCompleteResponse(
        "COMPLETED",
        content.dictionaryEntryId(),
        content.version(),
        content.word(),
        null,
        null,
        content.sourceLanguage(),
        content.targetLanguage(),
        content.entryType().name(),
        content.meanings().stream().map(this::toMeaning).toList(),
        new DictionaryQuotaResponse(usage.limit(), usage.used(), usage.remaining()));
  }

  default DictionaryCompleteResponse toSpelling(
      String original, String suggested, String source, String target) {
    return new DictionaryCompleteResponse(
        "SPELLING_SUGGESTION",
        null,
        null,
        null,
        original,
        suggested,
        source,
        target,
        null,
        null,
        null);
  }

  default AiUsageResponse toUsage(AiUsageSnapshot snapshot) {
    return new AiUsageResponse(
        snapshot.date(),
        snapshot.timeZone(),
        snapshot.limit(),
        snapshot.used(),
        snapshot.remaining(),
        snapshot.reserved());
  }
}
