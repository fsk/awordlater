package life.awordlater.word.entity;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import life.awordlater.shared.persistence.VersionedEntity;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;

@Entity
@Table(name = "words")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WordEntity extends VersionedEntity {

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(nullable = false, length = 150)
  private String word;

  @Column(length = 60)
  private String language;

  @Column(name = "synonyms_specified", nullable = false)
  private boolean synonymsSpecified;

  @ElementCollection(fetch = FetchType.LAZY)
  @CollectionTable(
      name = "word_meanings",
      joinColumns =
          @JoinColumn(
              name = "word_id",
              nullable = false,
              foreignKey = @ForeignKey(name = "fk_word_meanings_word")))
  @OrderColumn(name = "position")
  @Column(name = "meaning", nullable = false, length = 300)
  @BatchSize(size = 128)
  private List<String> meanings = new ArrayList<>();

  @ElementCollection(fetch = FetchType.LAZY)
  @CollectionTable(
      name = "word_synonyms",
      joinColumns =
          @JoinColumn(
              name = "word_id",
              nullable = false,
              foreignKey = @ForeignKey(name = "fk_word_synonyms_word")))
  @OrderColumn(name = "position")
  @Column(name = "synonym", nullable = false, length = 150)
  @BatchSize(size = 128)
  private List<String> synonyms = new ArrayList<>();

  @Builder
  private WordEntity(
      UUID ownerId, String word, String language, List<String> meanings, List<String> synonyms) {
    this.ownerId = ownerId;
    updateContent(word, language, meanings, synonyms);
  }

  public void updateContent(
      String word, String language, List<String> meanings, List<String> synonyms) {
    this.word = word;
    this.language = language;
    this.meanings.clear();
    this.meanings.addAll(List.copyOf(meanings));
    this.synonymsSpecified = synonyms != null;
    this.synonyms.clear();
    if (synonyms != null) {
      this.synonyms.addAll(List.copyOf(synonyms));
    }
  }

  public List<String> getMeanings() {
    return List.copyOf(meanings);
  }

  public List<String> getSynonyms() {
    return synonymsSpecified ? List.copyOf(synonyms) : null;
  }
}
