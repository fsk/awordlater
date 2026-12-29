package life.awordlater.plan.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlanEntityTest {

  @Test
  void replayComparisonRequiresTheSameNormalizedPayload() {
    Instant start = Instant.parse("2026-12-27T12:02:00Z");
    PlanEntity plan =
        PlanEntity.builder()
            .ownerId(UUID.randomUUID())
            .clientPlanId(UUID.randomUUID())
            .startAt(start)
            .minutes(12)
            .reminderCount(3)
            .build();

    assertThat(plan.matchesRequest(start, 12, 3)).isTrue();
    assertThat(plan.matchesRequest(start, 12, 4)).isFalse();
    assertThat(plan.matchesRequest(start.plusSeconds(1), 12, 3)).isFalse();
    assertThat(plan.matchesRequest(start, 13, 3)).isFalse();
  }

  @Test
  void storedEventsAreReturnedAsADefensiveCopy() {
    Instant start = Instant.parse("2026-12-27T12:02:00Z");
    UUID wordId = UUID.fromString("33333333-3333-3333-3333-333333333333");
    PlanEntity plan =
        PlanEntity.builder()
            .ownerId(UUID.randomUUID())
            .clientPlanId(UUID.randomUUID())
            .startAt(start)
            .minutes(12)
            .reminderCount(1)
            .build();
    plan.addEvent(wordId, start, 0);

    assertThat(plan.getEvents()).hasSize(1);
    assertThat(plan.getEvents().getFirst().getWordId()).isEqualTo(wordId);
    assertThat(plan.getEvents().getFirst().getScheduledAt()).isEqualTo(start);
    assertThatThrownBy(() -> plan.getEvents().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }
}
