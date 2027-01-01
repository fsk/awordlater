package life.awordlater.word.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;
import life.awordlater.shared.persistence.BaseEntity;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "word_senses")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WordSenseEntity extends BaseEntity {

  @Column(name = "word_id", nullable = false)
  private UUID wordId;

  @Column(nullable = false, length = 300)
  private String meaning;

  @Column(nullable = false)
  private int position;

  @Column(name = "part_of_speech", length = 32)
  private String partOfSpeech;

  public static WordSenseEntity create(UUID wordId, String meaning, int position) {
    WordSenseEntity entity = new WordSenseEntity();
    entity.wordId = wordId;
    entity.meaning = meaning;
    entity.position = position;
    return entity;
  }

  public void replaceMeaning(String meaning) {
    this.meaning = meaning;
  }

  public void replacePartOfSpeech(String partOfSpeech) {
    this.partOfSpeech = partOfSpeech;
  }

  public void changePosition(int position) {
    this.position = position;
  }
}
