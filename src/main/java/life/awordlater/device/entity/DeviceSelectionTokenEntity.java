package life.awordlater.device.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import life.awordlater.device.model.DevicePlatform;
import life.awordlater.shared.persistence.AuditableEntity;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "device_selection_tokens")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DeviceSelectionTokenEntity extends AuditableEntity {

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "token_digest", nullable = false, unique = true, length = 64)
  private String tokenDigest;

  @Column(name = "installation_id", nullable = false)
  private UUID installationId;

  @Column(name = "display_name", nullable = false, length = 80)
  private String displayName;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private DevicePlatform platform;

  @Column(name = "expires_at", nullable = false)
  private Instant expiresAt;

  @Column(name = "consumed_at")
  private Instant consumedAt;

  public static DeviceSelectionTokenEntity issue(
      UUID ownerId,
      String tokenDigest,
      UUID installationId,
      String displayName,
      DevicePlatform platform,
      Instant expiresAt) {
    DeviceSelectionTokenEntity entity = new DeviceSelectionTokenEntity();
    entity.ownerId = Objects.requireNonNull(ownerId, "ownerId");
    entity.tokenDigest = Objects.requireNonNull(tokenDigest, "tokenDigest");
    entity.installationId = Objects.requireNonNull(installationId, "installationId");
    entity.displayName = DeviceEntity.requireDisplayName(displayName);
    entity.platform = Objects.requireNonNull(platform, "platform");
    entity.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
    return entity;
  }

  public boolean usableAt(Instant at) {
    return consumedAt == null && at.isBefore(expiresAt);
  }

  public void consume(Instant at) {
    if (!usableAt(at)) {
      throw new IllegalStateException("selection token is not usable");
    }
    this.consumedAt = at;
  }
}
