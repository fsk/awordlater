package life.awordlater.word.mapper;

import java.util.List;
import life.awordlater.shared.mapper.CentralMapperConfig;
import life.awordlater.word.dto.response.ExampleResponse;
import life.awordlater.word.dto.response.SenseResponse;
import life.awordlater.word.dto.response.VocabularyWordResponse;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.entity.WordExampleEntity;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface VocabularyMapper {

  ExampleResponse toExample(WordExampleEntity entity);

  List<ExampleResponse> toExamples(List<WordExampleEntity> entities);

  @Mapping(target = "id", source = "word.id")
  @Mapping(target = "word", source = "word.word")
  @Mapping(target = "sourceLanguage", source = "word.sourceLanguage")
  @Mapping(target = "targetLanguage", source = "word.targetLanguage")
  @Mapping(target = "deletedAt", source = "word.deletedAt")
  @Mapping(target = "meanings", source = "meanings")
  @Mapping(target = "entryType", source = "word.entryType")
  @Mapping(target = "learned", expression = "java(word.learned())")
  VocabularyWordResponse toResponse(WordEntity word, List<SenseResponse> meanings);
}
