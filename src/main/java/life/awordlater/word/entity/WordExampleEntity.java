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
@Table(name = "word_examples")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WordExampleEntity extends BaseEntity {

  @Column(name = "sense_id", nullable = false)
  private UUID senseId;

  @Column(nullable = false, length = 500)
  private String sentence;

  @Column(length = 500)
  private String translation;

  @Column(nullable = false)
  private int position;

  public static WordExampleEntity create(
      UUID senseId, String sentence, String translation, int position) {
    WordExampleEntity entity = new WordExampleEntity();
    entity.senseId = senseId;
    entity.sentence = sentence;
    entity.translation = translation;
    entity.position = position;
    return entity;
  }
}
