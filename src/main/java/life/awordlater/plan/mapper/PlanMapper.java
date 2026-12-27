package life.awordlater.plan.mapper;

import java.util.List;
import life.awordlater.plan.dto.response.ReminderEventResponse;
import life.awordlater.plan.entity.PlanEventEntity;
import life.awordlater.shared.mapper.CentralMapperConfig;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface PlanMapper {

  @Mapping(target = "at", source = "scheduledAt")
  ReminderEventResponse toResponse(PlanEventEntity event);

  List<ReminderEventResponse> toResponses(List<PlanEventEntity> events);
}
