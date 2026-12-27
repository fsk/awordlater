package life.awordlater.plan.mapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.dto.response.ReminderEventResponse;
import life.awordlater.plan.entity.PlanEntity;
import life.awordlater.plan.entity.PlanEventEntity;
import life.awordlater.shared.mapper.CentralMapperConfig;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface PlanMapper {

  @Mapping(target = "ownerId", source = "ownerId")
  @Mapping(target = "clientPlanId", source = "clientPlanId")
  @Mapping(target = "startAt", source = "startAt")
  @Mapping(target = "minutes", source = "request.minutes")
  @Mapping(target = "reminderCount", source = "request.count")
  PlanEntity toEntity(PlanRequest request, UUID ownerId, UUID clientPlanId, Instant startAt);

  @Mapping(target = "at", source = "scheduledAt")
  ReminderEventResponse toResponse(PlanEventEntity event);

  List<ReminderEventResponse> toResponses(List<PlanEventEntity> events);
}
