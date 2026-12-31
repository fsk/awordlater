package life.awordlater.word.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import life.awordlater.word.dto.response.SenseResponse;
import life.awordlater.word.dto.response.VocabularyWordResponse;
import life.awordlater.word.entity.WordEntity;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

class VocabularyMapperTest {

  private final VocabularyMapper mapper = Mappers.getMapper(VocabularyMapper.class);

  @Test
  void mapsStructuredMeaningsWithoutInventingCollections() {
    WordEntity entity =
        WordEntity.builder()
            .ownerId(UUID.randomUUID())
            .word("abandon")
            .language(null)
            .meanings(List.of("terk etmek"))
            .synonyms(null)
            .build();
    entity.classify("abandon", "abandon", "en", "tr");
    SenseResponse sense =
        new SenseResponse(
            UUID.randomUUID(),
            "terk etmek",
            List.of("leave"),
            List.of(),
            List.of(),
            List.of(),
            List.of());

    VocabularyWordResponse response = mapper.toResponse(entity, List.of(sense));

    assertThat(response.word()).isEqualTo("abandon");
    assertThat(response.sourceLanguage()).isEqualTo("en");
    assertThat(response.targetLanguage()).isEqualTo("tr");
    assertThat(response.meanings()).containsExactly(sense);
    assertThat(response.deletedAt()).isNull();
  }
}
