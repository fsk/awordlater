package life.awordlater.plan.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.dto.response.ReminderEventResponse;
import life.awordlater.plan.entity.PlanEntity;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

class PlanMapperTest {

  private final PlanMapper mapper = Mappers.getMapper(PlanMapper.class);

  @Test
  void mapsOwnerClientPlanAndRequestFields() {
    UUID ownerId = UUID.randomUUID();
    UUID clientPlanId = UUID.randomUUID();
    Instant startAt = Instant.parse("2030-01-01T08:00:00.123456Z");
    PlanRequest request = new PlanRequest(Instant.parse("2030-01-01T08:00:00.123456789Z"), 12, 3);

    PlanEntity entity = mapper.toEntity(request, ownerId, clientPlanId, startAt);

    assertThat(entity.getOwnerId()).isEqualTo(ownerId);
    assertThat(entity.getClientPlanId()).isEqualTo(clientPlanId);
    assertThat(entity.getStartAt()).isEqualTo(startAt);
    assertThat(entity.getMinutes()).isEqualTo(12);
    assertThat(entity.getReminderCount()).isEqualTo(3);
    assertThat(entity.getEvents()).isEmpty();
    assertThat(entity.getId()).isNull();
    assertThat(entity.getCreatedAt()).isNull();
    assertThat(entity.getUpdatedAt()).isNull();
  }

  @Test
  void preservesPreparedMicrosecondTimestamp() {
    Instant prepared =
        Instant.parse("2030-01-01T08:00:00.123456789Z").truncatedTo(ChronoUnit.MICROS);

    PlanEntity entity =
        mapper.toEntity(
            new PlanRequest(Instant.parse("2030-01-01T08:00:00.123456789Z"), 10, 2),
            UUID.randomUUID(),
            UUID.randomUUID(),
            prepared);

    assertThat(entity.getStartAt()).isEqualTo(prepared);
    assertThat(entity.getStartAt().getNano()).isEqualTo(123456000);
  }

  @Test
  void mapsEventResponsesWithoutExposingRelationships() {
    PlanEntity plan =
        mapper.toEntity(
            new PlanRequest(Instant.parse("2030-01-01T08:00:00Z"), 12, 2),
            UUID.randomUUID(),
            UUID.randomUUID(),
            Instant.parse("2030-01-01T08:00:00Z"));
    UUID firstWord = UUID.randomUUID();
    UUID secondWord = UUID.randomUUID();
    plan.addEvent(firstWord, Instant.parse("2030-01-01T08:01:00Z"), 0);
    plan.addEvent(secondWord, Instant.parse("2030-01-01T08:02:00Z"), 1);

    List<ReminderEventResponse> responses = mapper.toResponses(plan.getEvents());

    assertThat(responses)
        .containsExactly(
            new ReminderEventResponse(Instant.parse("2030-01-01T08:01:00Z"), firstWord),
            new ReminderEventResponse(Instant.parse("2030-01-01T08:02:00Z"), secondWord));
  }
}
