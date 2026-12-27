package life.awordlater.plan.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ReminderPlannerTest {

  @Test
  void createsOneEventPerRequestedReminderInsideTheWindow() {
    Instant start = Instant.parse("2026-12-27T18:00:00Z");
    List<UUID> words =
        List.of(
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000001"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000002"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000003"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000004"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000005"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000006"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000007"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000008"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000009"));

    ReminderPlanner.Schedule schedule =
        new ReminderPlanner().plan(start, 12, 10, words, ZoneOffset.UTC);

    assertThat(schedule.events()).hasSize(10);
    assertThat(schedule.events())
        .allMatch(
            event ->
                !event.at().isBefore(start) && event.at().isBefore(start.plusSeconds(12 * 60L)));
    Set<UUID> firstNine =
        schedule.events().stream()
            .limit(9)
            .map(ReminderPlanner.ScheduledReminder::wordId)
            .collect(Collectors.toSet());
    assertThat(firstNine).hasSize(9);
    assertThat(schedule.remindersByDay().values().stream().mapToInt(Integer::intValue).sum())
        .isEqualTo(10);
  }
}
