package life.awordlater.word.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "account_language_pairs")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AccountLanguagePairEntity {

  @Id
  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "source_language", length = 35)
  private String sourceLanguage;

  @Column(name = "target_language", length = 35)
  private String targetLanguage;

  @Column(name = "selection_required", nullable = false)
  private boolean selectionRequired;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  public static AccountLanguagePairEntity selected(
      UUID ownerId, String sourceLanguage, String targetLanguage, Instant now) {
    AccountLanguagePairEntity entity = new AccountLanguagePairEntity();
    entity.ownerId = ownerId;
    entity.sourceLanguage = sourceLanguage;
    entity.targetLanguage = targetLanguage;
    entity.selectionRequired = false;
    entity.createdAt = now;
    entity.updatedAt = now;
    return entity;
  }

  public void retain(String sourceLanguage, String targetLanguage, Instant now) {
    this.sourceLanguage = sourceLanguage;
    this.targetLanguage = targetLanguage;
    this.selectionRequired = false;
    this.updatedAt = now;
  }

  public void requireSelection(Instant now) {
    this.selectionRequired = true;
    this.updatedAt = now;
  }

  public void clearRestriction(Instant now) {
    this.selectionRequired = false;
    this.updatedAt = now;
  }

  public boolean matches(String sourceLanguage, String targetLanguage) {
    return sourceLanguage.equals(this.sourceLanguage) && targetLanguage.equals(this.targetLanguage);
  }
}
