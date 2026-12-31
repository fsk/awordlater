package life.awordlater.device.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.device.entity.DeviceEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeviceRepository extends JpaRepository<DeviceEntity, UUID> {

  Optional<DeviceEntity> findByIdAndOwnerId(UUID id, UUID ownerId);

  Optional<DeviceEntity> findByOwnerIdAndInstallationIdAndRevokedAtIsNull(
      UUID ownerId, UUID installationId);

  List<DeviceEntity> findByOwnerIdAndRevokedAtIsNullOrderByRegisteredAtAscIdAsc(UUID ownerId);

  @Query(
      """
      select count(distinct device.id)
      from DeviceEntity device, SessionEntity session
      where device.ownerId = :ownerId
        and device.revokedAt is null
        and session.deviceId = device.id
        and session.ownerId = device.ownerId
        and session.expiresAt > :now
      """)
  long countActiveSlots(@Param("ownerId") UUID ownerId, @Param("now") java.time.Instant now);
}
