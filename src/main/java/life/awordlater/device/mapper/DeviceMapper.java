package life.awordlater.device.mapper;

import life.awordlater.device.dto.response.DeviceResponse;
import life.awordlater.device.entity.DeviceEntity;
import life.awordlater.shared.mapper.CentralMapperConfig;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface DeviceMapper {

  @Mapping(target = "id", source = "device.id")
  @Mapping(target = "displayName", source = "device.displayName")
  @Mapping(target = "platform", source = "device.platform")
  @Mapping(target = "registeredAt", source = "device.registeredAt")
  @Mapping(target = "lastSeenAt", source = "device.lastSeenAt")
  @Mapping(target = "notificationsEnabled", source = "device.notificationsEnabled")
  @Mapping(target = "current", source = "current")
  DeviceResponse toResponse(DeviceEntity device, boolean current);
}
