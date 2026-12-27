package life.awordlater.word.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import life.awordlater.word.dto.response.WordResponse;
import life.awordlater.word.entity.WordEntity;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

class WordMapperTest {

  private final WordMapper mapper = Mappers.getMapper(WordMapper.class);

  @Test
  void preservesNullSynonymsAndNestedContent() {
    WordEntity entity =
        WordEntity.builder()
            .ownerId(UUID.randomUUID())
            .word("Eventually")
            .language(null)
            .meanings(List.of("Sonunda", "Nihayetinde"))
            .synonyms(null)
            .build();

    WordResponse response = mapper.toResponse(entity);

    assertThat(response.content().word()).isEqualTo("Eventually");
    assertThat(response.content().meanings()).containsExactly("Sonunda", "Nihayetinde");
    assertThat(response.content().synonyms()).isNull();
    assertThat(response.content().language()).isNull();
  }

  @Test
  void preservesEmptySynonymsAndOrdering() {
    WordEntity entity =
        WordEntity.builder()
            .ownerId(UUID.randomUUID())
            .word("Eventually")
            .language("İngilizce")
            .meanings(List.of("Sonunda"))
            .synonyms(List.of())
            .build();

    WordResponse response = mapper.toResponse(entity);

    assertThat(response.content().synonyms()).isEmpty();
    assertThat(response.content().language()).isEqualTo("İngilizce");
  }
}
