package life.awordlater.device.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import life.awordlater.device.model.DevicePlatform;
import life.awordlater.shared.persistence.VersionedEntity;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "devices")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DeviceEntity extends VersionedEntity {

  static final Duration LAST_SEEN_RESOLUTION = Duration.ofMinutes(15);

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "installation_id", nullable = false)
  private UUID installationId;

  @Column(name = "credential_digest", nullable = false, length = 64)
  private String credentialDigest;

  @Column(name = "display_name", nullable = false, length = 80)
  private String displayName;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private DevicePlatform platform;

  @Column(name = "notifications_enabled", nullable = false)
  private boolean notificationsEnabled;

  @Column(name = "registered_at", nullable = false)
  private Instant registeredAt;

  @Column(name = "last_seen_at", nullable = false)
  private Instant lastSeenAt;

  @Column(name = "revoked_at")
  private Instant revokedAt;

  public static DeviceEntity register(
      UUID ownerId,
      UUID installationId,
      String credentialDigest,
      String displayName,
      DevicePlatform platform,
      Instant registeredAt) {
    DeviceEntity entity = new DeviceEntity();
    entity.ownerId = Objects.requireNonNull(ownerId, "ownerId");
    entity.installationId = Objects.requireNonNull(installationId, "installationId");
    entity.credentialDigest = Objects.requireNonNull(credentialDigest, "credentialDigest");
    entity.displayName = requireDisplayName(displayName);
    entity.platform = Objects.requireNonNull(platform, "platform");
    entity.notificationsEnabled = true;
    entity.registeredAt = Objects.requireNonNull(registeredAt, "registeredAt");
    entity.lastSeenAt = registeredAt;
    return entity;
  }

  public boolean active() {
    return revokedAt == null;
  }

  public boolean credentialMatches(String digest) {
    return credentialDigest.equals(digest);
  }

  public void rename(String displayName) {
    requireActive();
    this.displayName = requireDisplayName(displayName);
  }

  public void changeNotificationsEnabled(boolean enabled) {
    requireActive();
    this.notificationsEnabled = enabled;
  }

  public void revoke(Instant at) {
    Objects.requireNonNull(at, "at");
    if (revokedAt != null) {
      return;
    }
    this.revokedAt = at;
  }

  public boolean touch(Instant at) {
    Objects.requireNonNull(at, "at");
    if (revokedAt != null) {
      return false;
    }
    if (lastSeenAt.plus(LAST_SEEN_RESOLUTION).isAfter(at)) {
      return false;
    }
    this.lastSeenAt = at;
    return true;
  }

  private void requireActive() {
    if (revokedAt != null) {
      throw new IllegalStateException("revoked devices cannot be updated");
    }
  }

  static String requireDisplayName(String displayName) {
    if (displayName == null || displayName.isBlank() || displayName.length() > 80) {
      throw new IllegalArgumentException("device display name is invalid");
    }
    return displayName.trim();
  }
}
