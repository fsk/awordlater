package life.awordlater.word.mapper;

import life.awordlater.shared.mapper.CentralMapperConfig;
import life.awordlater.word.dto.response.WordContentResponse;
import life.awordlater.word.dto.response.WordResponse;
import life.awordlater.word.entity.WordEntity;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface WordMapper {

  @Mapping(target = "content", source = "entity")
  WordResponse toResponse(WordEntity entity);

  WordContentResponse toContent(WordEntity entity);
}
