package life.awordlater.device;

import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

public final class DevicePersistenceFixtures {

  private DevicePersistenceFixtures() {}

  public static UUID insertDevice(JdbcTemplate jdbc, UUID ownerId, Instant now) {
    UUID deviceId = UUID.randomUUID();
    jdbc.update(
        """
        insert into devices(
            id, owner_id, installation_id, credential_digest, display_name, platform,
            notifications_enabled, registered_at, last_seen_at, created_at, updated_at, version)
        values (?, ?, ?, ?, 'Fixture', 'IOS', true, ?, ?, ?, ?, 0)
        """,
        deviceId,
        ownerId,
        UUID.randomUUID(),
        "a".repeat(64),
        java.sql.Timestamp.from(now),
        java.sql.Timestamp.from(now),
        java.sql.Timestamp.from(now),
        java.sql.Timestamp.from(now));
    return deviceId;
  }
}
