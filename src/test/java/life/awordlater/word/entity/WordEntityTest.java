package life.awordlater.word.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WordEntityTest {

  @Test
  void replaceIdentityUpdatesDisplayNormalizedAndLanguages() {
    WordEntity entity =
        WordEntity.create(UUID.randomUUID(), "Eventually", "eventually", "en", "tr");

    entity.replaceIdentity("Later", "later", "en", "tr");

    assertThat(entity.getWord()).isEqualTo("Later");
    assertThat(entity.getNormalizedWord()).isEqualTo("later");
    assertThat(entity.getSourceLanguage()).isEqualTo("en");
    assertThat(entity.getTargetLanguage()).isEqualTo("tr");
  }

  @Test
  void recycleAndRestorePreserveIdentityAndClassification() {
    WordEntity entity = WordEntity.create(UUID.randomUUID(), "abandon", "abandon", "en", "tr");
    Instant deletedAt = Instant.parse("2026-01-15T12:00:00Z");

    entity.recycle(deletedAt);
    entity.recycle(deletedAt.plusSeconds(10));

    assertThat(entity.recycled()).isTrue();
    assertThat(entity.getDeletedAt()).isEqualTo(deletedAt);
    assertThat(entity.getNormalizedWord()).isEqualTo("abandon");
    assertThat(entity.getLearningRevision()).isEqualTo(1L);
    assertThat(entity.getEligibilityChangedAt()).isEqualTo(deletedAt);

    Instant restoredAt = deletedAt.plusSeconds(20);
    entity.restore(restoredAt);
    assertThat(entity.recycled()).isFalse();
    assertThat(entity.getNormalizedWord()).isEqualTo("abandon");
    assertThat(entity.getLearningRevision()).isEqualTo(2L);
    assertThat(entity.getEligibilityChangedAt()).isEqualTo(restoredAt);
  }

  @Test
  void contentRevisionAndClassificationAreRecordedWithoutClearingProvenance() {
    WordEntity entity = WordEntity.create(UUID.randomUUID(), "abandon", "abandon", "en", "tr");
    UUID versionId = UUID.randomUUID();
    entity.replaceClassification("WORD", versionId);
    entity.recordContentChange();
    entity.recordContentChange();
    entity.replaceClassification("IDIOM", null);

    assertThat(entity.getContentRevision()).isEqualTo(2L);
    assertThat(entity.getEntryType()).isEqualTo("IDIOM");
    assertThat(entity.getSourceDictionaryVersionId()).isEqualTo(versionId);
  }

  @Test
  void learnedStateCanBeMarkedAndReactivatedWithoutChangingIdentity() {
    WordEntity entity = WordEntity.create(UUID.randomUUID(), "abandon", "abandon", "en", "tr");
    Instant learnedAt = Instant.parse("2026-06-01T08:00:00Z");

    entity.markLearned(learnedAt);
    assertThat(entity.learned()).isTrue();
    assertThat(entity.getLearnedAt()).isEqualTo(learnedAt);
    assertThat(entity.getLearningRevision()).isEqualTo(1L);
    assertThat(entity.getEligibilityChangedAt()).isEqualTo(learnedAt);

    Instant reactivatedAt = learnedAt.plusSeconds(30);
    entity.reactivate(reactivatedAt);
    assertThat(entity.learned()).isFalse();
    assertThat(entity.getNormalizedWord()).isEqualTo("abandon");
    assertThat(entity.getLearningRevision()).isEqualTo(2L);
    assertThat(entity.getEligibilityChangedAt()).isEqualTo(reactivatedAt);

    entity.markLearned(reactivatedAt.plusSeconds(5));
    entity.reactivate();
    assertThat(entity.learned()).isFalse();
    assertThat(entity.getLearningRevision()).isEqualTo(4L);

    entity.bumpLearningRevision();
    assertThat(entity.getLearningRevision()).isEqualTo(5L);
  }
}
