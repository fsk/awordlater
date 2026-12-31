package life.awordlater.account.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.account.entity.SessionEntity;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

class SessionMapperTest {

  private final SessionMapper mapper = Mappers.getMapper(SessionMapper.class);

  @Test
  void mapsOwnerDigestAndExpiration() {
    UUID ownerId = UUID.randomUUID();
    UUID deviceId = UUID.randomUUID();
    Instant expiresAt = Instant.parse("2030-01-01T00:00:00Z");

    SessionEntity entity = mapper.toEntity(ownerId, "digest-value", expiresAt, deviceId);

    assertThat(entity.getOwnerId()).isEqualTo(ownerId);
    assertThat(entity.getTokenDigest()).isEqualTo("digest-value");
    assertThat(entity.getExpiresAt()).isEqualTo(expiresAt);
    assertThat(entity.getDeviceId()).isEqualTo(deviceId);
    assertThat(entity.getId()).isNull();
    assertThat(entity.getCreatedAt()).isNull();
    assertThat(entity.getUpdatedAt()).isNull();
  }
}
