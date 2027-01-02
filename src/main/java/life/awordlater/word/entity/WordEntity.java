package life.awordlater.word.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.shared.persistence.VersionedEntity;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "words")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WordEntity extends VersionedEntity {

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(nullable = false, length = 150)
  private String word;

  @Column(name = "normalized_word", nullable = false, length = 150)
  private String normalizedWord;

  @Column(name = "source_language", nullable = false, length = 35)
  private String sourceLanguage;

  @Column(name = "target_language", nullable = false, length = 35)
  private String targetLanguage;

  @Column(name = "deleted_at")
  private Instant deletedAt;

  @Column(name = "content_revision", nullable = false)
  private long contentRevision;

  @Column(name = "entry_type", length = 32)
  private String entryType;

  @Column(name = "source_dictionary_version_id")
  private UUID sourceDictionaryVersionId;

  @Column(name = "learned_at")
  private Instant learnedAt;

  @Column(name = "eligibility_changed_at", nullable = false)
  private Instant eligibilityChangedAt;

  @Column(name = "learning_revision", nullable = false)
  private long learningRevision;

  @Column(name = "eligibility_revision", nullable = false)
  private long eligibilityRevision;

  public static WordEntity create(
      UUID ownerId,
      String displayWord,
      String normalizedWord,
      String sourceLanguage,
      String targetLanguage) {
    WordEntity entity = new WordEntity();
    entity.ownerId = ownerId;
    entity.contentRevision = 0;
    entity.replaceIdentity(displayWord, normalizedWord, sourceLanguage, targetLanguage);
    entity.eligibilityChangedAt = Instant.EPOCH;
    entity.learningRevision = 0;
    entity.eligibilityRevision = 0;
    return entity;
  }

  public void touchEligibility(Instant at) {
    this.eligibilityChangedAt = at;
  }

  public void touchEligibility(Instant at, long revision) {
    this.eligibilityChangedAt = at;
    this.eligibilityRevision = revision;
  }

  public void bumpLearningRevision() {
    this.learningRevision = this.learningRevision + 1;
  }

  public void recordContentChange() {
    this.contentRevision = this.contentRevision + 1;
  }

  public void replaceIdentity(
      String displayWord, String normalizedWord, String sourceLanguage, String targetLanguage) {
    this.word = displayWord;
    this.normalizedWord = normalizedWord;
    this.sourceLanguage = sourceLanguage;
    this.targetLanguage = targetLanguage;
  }

  public void replaceClassification(String entryType, UUID sourceDictionaryVersionId) {
    this.entryType = entryType;
    if (sourceDictionaryVersionId != null) {
      this.sourceDictionaryVersionId = sourceDictionaryVersionId;
    }
  }

  public void recycle(Instant deletedAt) {
    if (this.deletedAt == null) {
      this.deletedAt = deletedAt;
      touchEligibility(deletedAt);
      bumpLearningRevision();
    }
  }

  public void restore() {
    this.deletedAt = null;
  }

  public void restore(Instant at) {
    this.deletedAt = null;
    touchEligibility(at);
    bumpLearningRevision();
  }

  public boolean recycled() {
    return deletedAt != null;
  }

  public boolean learned() {
    return learnedAt != null;
  }

  public void markLearned(Instant at) {
    this.learnedAt = at;
    touchEligibility(at);
    bumpLearningRevision();
  }

  public void reactivate() {
    this.learnedAt = null;
    bumpLearningRevision();
  }

  public void reactivate(Instant at) {
    this.learnedAt = null;
    touchEligibility(at);
    bumpLearningRevision();
  }
}
