package life.awordlater.account.mapper;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.account.entity.SessionEntity;
import life.awordlater.shared.mapper.CentralMapperConfig;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface SessionMapper {

  @Mapping(target = "ownerId", source = "ownerId")
  @Mapping(target = "tokenDigest", source = "tokenDigest")
  @Mapping(target = "expiresAt", source = "expiresAt")
  @Mapping(target = "deviceId", source = "deviceId")
  SessionEntity toEntity(UUID ownerId, String tokenDigest, Instant expiresAt, UUID deviceId);
}
