package life.awordlater.word.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.word.entity.WordEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WordRepository extends JpaRepository<WordEntity, UUID> {

  List<WordEntity> findByOwnerIdOrderByUpdatedAtDesc(UUID ownerId);

  List<WordEntity> findByOwnerId(UUID ownerId);

  Optional<WordEntity> findByIdAndOwnerId(UUID id, UUID ownerId);

  long deleteByIdAndOwnerId(UUID id, UUID ownerId);
}
