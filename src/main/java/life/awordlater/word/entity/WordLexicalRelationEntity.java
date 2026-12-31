package life.awordlater.word.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.UUID;
import life.awordlater.shared.persistence.BaseEntity;
import life.awordlater.word.model.LanguageSide;
import life.awordlater.word.model.LexicalRelationType;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "word_lexical_relations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WordLexicalRelationEntity extends BaseEntity {

  @Column(name = "sense_id", nullable = false)
  private UUID senseId;

  @Enumerated(EnumType.STRING)
  @Column(name = "relation_type", nullable = false, length = 16)
  private LexicalRelationType relationType;

  @Enumerated(EnumType.STRING)
  @Column(name = "language_side", nullable = false, length = 16)
  private LanguageSide languageSide;

  @Column(nullable = false, length = 150)
  private String text;

  @Column(nullable = false)
  private int position;

  public static WordLexicalRelationEntity create(
      UUID senseId,
      LexicalRelationType relationType,
      LanguageSide languageSide,
      String text,
      int position) {
    WordLexicalRelationEntity entity = new WordLexicalRelationEntity();
    entity.senseId = senseId;
    entity.relationType = relationType;
    entity.languageSide = languageSide;
    entity.text = text;
    entity.position = position;
    return entity;
  }
}
