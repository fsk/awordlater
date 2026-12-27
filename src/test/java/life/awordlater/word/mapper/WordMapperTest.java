package life.awordlater.word.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import life.awordlater.word.dto.request.WordRequest;
import life.awordlater.word.dto.response.WordResponse;
import life.awordlater.word.entity.WordEntity;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

class WordMapperTest {

  private final WordMapper mapper = Mappers.getMapper(WordMapper.class);

  @Test
  void mapsCompleteCreationAndLeavesTechnicalFieldsUnset() {
    UUID ownerId = UUID.randomUUID();
    WordRequest request =
        new WordRequest(
            "Eventually", List.of("Sonunda", "Nihayetinde"), List.of("Ultimately"), "İngilizce");

    WordEntity entity = mapper.toEntity(request, ownerId);

    assertThat(entity.getOwnerId()).isEqualTo(ownerId);
    assertThat(entity.getWord()).isEqualTo("Eventually");
    assertThat(entity.getLanguage()).isEqualTo("İngilizce");
    assertThat(entity.getMeanings()).containsExactly("Sonunda", "Nihayetinde");
    assertThat(entity.getSynonyms()).containsExactly("Ultimately");
    assertThat(entity.getId()).isNull();
    assertThat(entity.getCreatedAt()).isNull();
    assertThat(entity.getUpdatedAt()).isNull();
    assertThat(entity.getVersion()).isNull();
  }

  @Test
  void preservesNullLanguageAndNullSynonyms() {
    WordEntity entity =
        mapper.toEntity(
            new WordRequest("Eventually", List.of("Sonunda"), null, null), UUID.randomUUID());

    assertThat(entity.getLanguage()).isNull();
    assertThat(entity.getSynonyms()).isNull();
    WordResponse response = mapper.toResponse(entity);
    assertThat(response.content().language()).isNull();
    assertThat(response.content().synonyms()).isNull();
  }

  @Test
  void preservesEmptySynonymsAndOrdering() {
    WordEntity entity =
        mapper.toEntity(
            new WordRequest(
                "Eventually", List.of("Sonunda", "Nihayetinde"), List.of(), "İngilizce"),
            UUID.randomUUID());

    WordResponse response = mapper.toResponse(entity);

    assertThat(entity.getSynonyms()).isEmpty();
    assertThat(response.content().meanings()).containsExactly("Sonunda", "Nihayetinde");
    assertThat(response.content().synonyms()).isEmpty();
    assertThat(response.content().language()).isEqualTo("İngilizce");
  }

  @Test
  void preservesDuplicateMeaningsAndCollectionOrder() {
    WordEntity entity =
        mapper.toEntity(
            new WordRequest(
                "Eventually",
                List.of("Sonunda", "Sonunda", "Nihayetinde"),
                List.of("Ultimately", "Ultimately"),
                null),
            UUID.randomUUID());

    assertThat(entity.getMeanings()).containsExactly("Sonunda", "Sonunda", "Nihayetinde");
    assertThat(entity.getSynonyms()).containsExactly("Ultimately", "Ultimately");
    assertThat(mapper.toContent(entity).meanings())
        .containsExactly("Sonunda", "Sonunda", "Nihayetinde");
  }

  @Test
  void copiesRequestCollectionsDefensively() {
    List<String> meanings = new ArrayList<>(List.of("Sonunda"));
    List<String> synonyms = new ArrayList<>(List.of("Ultimately"));
    WordEntity entity =
        mapper.toEntity(new WordRequest("Eventually", meanings, synonyms, null), UUID.randomUUID());

    meanings.add("Nihayetinde");
    synonyms.add("Finally");

    assertThat(entity.getMeanings()).containsExactly("Sonunda");
    assertThat(entity.getSynonyms()).containsExactly("Ultimately");
  }

  @Test
  void mapsNestedResponseShapeAndCollectionResponses() {
    UUID ownerId = UUID.randomUUID();
    WordEntity first =
        mapper.toEntity(
            new WordRequest("Eventually", List.of("Sonunda"), List.of("Ultimately"), "İngilizce"),
            ownerId);
    WordEntity second =
        mapper.toEntity(new WordRequest("Later", List.of("Sonra"), null, null), ownerId);

    WordResponse response = mapper.toResponse(first);
    assertThat(response.id()).isEqualTo(first.getId());
    assertThat(response.content().word()).isEqualTo("Eventually");
    assertThat(response.content().meanings()).containsExactly("Sonunda");
    assertThat(response.content().synonyms()).containsExactly("Ultimately");
    assertThat(response.content().language()).isEqualTo("İngilizce");

    assertThat(mapper.toResponses(List.of(first, second)))
        .extracting(item -> item.content().word())
        .containsExactly("Eventually", "Later");
  }
}
