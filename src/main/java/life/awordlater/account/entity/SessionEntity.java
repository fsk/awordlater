package life.awordlater.account.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.shared.persistence.AuditableEntity;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "sessions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SessionEntity extends AuditableEntity {

  @Column(name = "token_digest", nullable = false, unique = true)
  private String tokenDigest;

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "expires_at", nullable = false)
  private Instant expiresAt;

  @Column(name = "device_id")
  private UUID deviceId;

  @Builder
  private SessionEntity(String tokenDigest, UUID ownerId, Instant expiresAt, UUID deviceId) {
    this.tokenDigest = tokenDigest;
    this.ownerId = ownerId;
    this.expiresAt = expiresAt;
    this.deviceId = deviceId;
  }
}
