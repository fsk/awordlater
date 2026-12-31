package life.awordlater.word.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import life.awordlater.word.entity.WordExampleEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WordExampleRepository extends JpaRepository<WordExampleEntity, UUID> {

  List<WordExampleEntity> findBySenseIdInOrderByPositionAsc(Collection<UUID> senseIds);

  void deleteBySenseIdIn(Collection<UUID> senseIds);
}
