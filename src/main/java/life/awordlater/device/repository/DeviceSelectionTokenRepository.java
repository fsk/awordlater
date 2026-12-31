package life.awordlater.device.repository;

import java.util.Optional;
import java.util.UUID;
import life.awordlater.device.entity.DeviceSelectionTokenEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeviceSelectionTokenRepository
    extends JpaRepository<DeviceSelectionTokenEntity, UUID> {

  Optional<DeviceSelectionTokenEntity> findByTokenDigest(String tokenDigest);

  @Query(
      """
      select token.ownerId
      from DeviceSelectionTokenEntity token
      where token.tokenDigest = :tokenDigest
      """)
  Optional<UUID> findOwnerIdByTokenDigest(@Param("tokenDigest") String tokenDigest);
}
