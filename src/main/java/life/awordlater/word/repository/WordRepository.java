package life.awordlater.word.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.word.entity.WordEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WordRepository extends JpaRepository<WordEntity, UUID> {

  List<WordEntity> findByOwnerIdOrderByUpdatedAtDesc(UUID ownerId);

  @Query(
      """
      select w.id
      from WordEntity w
      where w.ownerId = :ownerId
      """)
  List<UUID> findIdsByOwnerId(@Param("ownerId") UUID ownerId);

  Optional<WordEntity> findByIdAndOwnerId(UUID id, UUID ownerId);

  long deleteByIdAndOwnerId(UUID id, UUID ownerId);
}
