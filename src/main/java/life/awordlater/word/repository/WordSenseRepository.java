package life.awordlater.word.repository;

import java.util.List;
import java.util.UUID;
import life.awordlater.word.entity.WordSenseEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WordSenseRepository extends JpaRepository<WordSenseEntity, UUID> {

  List<WordSenseEntity> findByWordIdOrderByPositionAsc(UUID wordId);

  List<WordSenseEntity> findByWordIdInOrderByWordIdAscPositionAsc(
      java.util.Collection<UUID> wordIds);

  void deleteByWordId(UUID wordId);
}
