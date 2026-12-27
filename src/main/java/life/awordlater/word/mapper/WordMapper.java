package life.awordlater.word.mapper;

import java.util.List;
import java.util.UUID;
import life.awordlater.shared.mapper.CentralMapperConfig;
import life.awordlater.word.dto.request.WordRequest;
import life.awordlater.word.dto.response.WordContentResponse;
import life.awordlater.word.dto.response.WordResponse;
import life.awordlater.word.entity.WordEntity;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface WordMapper {

  @Mapping(target = "ownerId", source = "ownerId")
  @Mapping(target = "word", source = "request.word")
  @Mapping(target = "language", source = "request.language")
  @Mapping(target = "meanings", source = "request.meanings")
  @Mapping(target = "synonyms", source = "request.synonyms")
  WordEntity toEntity(WordRequest request, UUID ownerId);

  @Mapping(target = "content", source = "entity")
  WordResponse toResponse(WordEntity entity);

  WordContentResponse toContent(WordEntity entity);

  List<WordResponse> toResponses(List<WordEntity> entities);
}
