package life.awordlater.word.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WordEntityTest {

  @Test
  void updateCopiesCollectionsAndPreservesNullSynonyms() {
    List<String> meanings = new ArrayList<>(List.of("Sonunda"));
    WordEntity entity =
        WordEntity.builder()
            .ownerId(UUID.randomUUID())
            .word("Eventually")
            .language("en")
            .meanings(meanings)
            .synonyms(null)
            .build();
    meanings.add("Nihayetinde");

    assertThat(entity.getMeanings()).containsExactly("Sonunda");
    assertThat(entity.getSynonyms()).isNull();
    assertThatThrownBy(() -> entity.getMeanings().add("x"))
        .isInstanceOf(UnsupportedOperationException.class);

    entity.updateContent("Eventually", "en", List.of("Sonunda"), List.of());
    assertThat(entity.getSynonyms()).isEmpty();
  }

  @Test
  void updateReplacesMeaningsAndSynonyms() {
    WordEntity entity =
        WordEntity.builder()
            .ownerId(UUID.randomUUID())
            .word("Eventually")
            .language(null)
            .meanings(List.of("Sonunda"))
            .synonyms(List.of("Ultimately"))
            .build();

    entity.updateContent("Later", "tr", List.of("Sonra"), null);

    assertThat(entity.getWord()).isEqualTo("Later");
    assertThat(entity.getLanguage()).isEqualTo("tr");
    assertThat(entity.getMeanings()).containsExactly("Sonra");
    assertThat(entity.getSynonyms()).isNull();
  }

  @Test
  void updateReplacesALargerSynonymListWithoutKeepingRemovedValues() {
    WordEntity entity =
        WordEntity.builder()
            .ownerId(UUID.randomUUID())
            .word("Eventually")
            .language("en")
            .meanings(List.of("Sonunda"))
            .synonyms(List.of("Ultimately", "Finally"))
            .build();

    entity.updateContent("Eventually", "en", List.of("Sonunda"), List.of("Later"));

    assertThat(entity.getSynonyms()).containsExactly("Later");
  }

  @Test
  void recycleAndRestorePreserveIdentityAndClassification() {
    WordEntity entity =
        WordEntity.builder()
            .ownerId(UUID.randomUUID())
            .word("abandon")
            .language(null)
            .meanings(List.of("terk etmek"))
            .synonyms(null)
            .build();
    assertThat(entity.classified()).isFalse();
    entity.classify("abandon", "abandon", "en", "tr");
    java.time.Instant deletedAt = java.time.Instant.parse("2026-01-15T12:00:00Z");

    entity.recycle(deletedAt);
    entity.recycle(deletedAt.plusSeconds(10));

    assertThat(entity.recycled()).isTrue();
    assertThat(entity.getDeletedAt()).isEqualTo(deletedAt);
    assertThat(entity.classified()).isTrue();
    assertThat(entity.getMeanings()).containsExactly("terk etmek");

    entity.restore();
    assertThat(entity.recycled()).isFalse();
    assertThat(entity.getNormalizedWord()).isEqualTo("abandon");
  }
}
