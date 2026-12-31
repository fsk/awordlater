package life.awordlater.word.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import life.awordlater.word.entity.WordLexicalRelationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WordLexicalRelationRepository
    extends JpaRepository<WordLexicalRelationEntity, UUID> {

  List<WordLexicalRelationEntity> findBySenseIdInOrderByPositionAsc(Collection<UUID> senseIds);

  void deleteBySenseIdIn(Collection<UUID> senseIds);
}
