package life.awordlater.usage.mapper;

import java.time.LocalDate;
import life.awordlater.shared.mapper.CentralMapperConfig;
import life.awordlater.usage.dto.response.UsageCountsResponse;
import life.awordlater.usage.dto.response.UsageResponse;
import life.awordlater.usage.entity.UsageDailyEntity;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface UsageMapper {

  @Mapping(target = "additions", source = "additionCount")
  @Mapping(target = "reminders", source = "reminderCount")
  UsageCountsResponse toCounts(UsageDailyEntity entity);

  @Mapping(target = "premium", source = "premium")
  @Mapping(target = "day", source = "day")
  @Mapping(target = "zone", source = "zone")
  @Mapping(target = "used", source = "used")
  UsageResponse toResponse(boolean premium, LocalDate day, String zone, UsageCountsResponse used);
}
