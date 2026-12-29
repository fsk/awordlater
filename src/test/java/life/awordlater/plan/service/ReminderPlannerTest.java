package life.awordlater.plan.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ReminderPlannerTest {

  private final ReminderPlanner planner = new ReminderPlanner();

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

    ReminderPlanner.Schedule schedule = planner.plan(start, 12, 10, words, ZoneOffset.UTC);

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
    assertChronological(schedule);
  }

  @Test
  void singleWordDictionaryRepeatsTheSameWord() {
    UUID word = UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000001");
    Instant start = Instant.parse("2026-12-27T18:00:00Z");

    ReminderPlanner.Schedule schedule = planner.plan(start, 10, 4, List.of(word), ZoneOffset.UTC);

    assertThat(schedule.events()).hasSize(4);
    assertThat(schedule.events()).allMatch(event -> event.wordId().equals(word));
    assertChronological(schedule);
  }

  @Test
  void moreRemindersThanWordsRepeatsFromAShuffledDeck() {
    List<UUID> words =
        List.of(
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000001"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000002"));
    Instant start = Instant.parse("2026-12-27T18:00:00Z");

    ReminderPlanner.Schedule schedule = planner.plan(start, 8, 5, words, ZoneOffset.UTC);

    assertThat(schedule.events()).hasSize(5);
    assertThat(schedule.events().stream().map(ReminderPlanner.ScheduledReminder::wordId))
        .allMatch(words::contains);
    Set<UUID> firstPass =
        schedule.events().stream()
            .limit(2)
            .map(ReminderPlanner.ScheduledReminder::wordId)
            .collect(Collectors.toSet());
    assertThat(firstPass).containsExactlyInAnyOrderElementsOf(words);
  }

  @Test
  void midnightCrossingAllocatesLocalCalendarDates() {
    Instant start = Instant.parse("2026-12-27T23:50:00Z");
    UUID word = UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000001");

    ReminderPlanner.Schedule schedule = planner.plan(start, 20, 4, List.of(word), ZoneOffset.UTC);

    assertThat(schedule.remindersByDay().keySet())
        .contains(LocalDate.parse("2026-12-27"), LocalDate.parse("2026-12-28"));
    assertThat(schedule.remindersByDay().values().stream().mapToInt(Integer::intValue).sum())
        .isEqualTo(4);
  }

  @Test
  void daylightSavingTransitionUsesZoneLocalDate() {
    Instant start = Instant.parse("2026-03-08T06:30:00Z");
    UUID word = UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000001");
    ZoneId newYork = ZoneId.of("America/New_York");

    ReminderPlanner.Schedule schedule = planner.plan(start, 30, 3, List.of(word), newYork);

    assertThat(schedule.events())
        .allMatch(
            event ->
                event.at().atZone(newYork).toLocalDate().equals(LocalDate.parse("2026-03-08")));
    assertThat(schedule.remindersByDay()).containsOnlyKeys(LocalDate.parse("2026-03-08"));
  }

  @Test
  void eachDeckCycleIsAPermutationAndLaterCyclesAreReshuffled() {
    List<UUID> words =
        List.of(
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000001"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000002"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000003"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000004"));
    Instant start = Instant.parse("2026-12-27T18:00:00Z");
    boolean sawDifferentSecondCycle = false;

    for (int trial = 0; trial < 40; trial++) {
      ReminderPlanner.Schedule schedule = planner.plan(start, 8, 8, words, ZoneOffset.UTC);
      List<UUID> firstCycle =
          schedule.events().stream()
              .limit(4)
              .map(ReminderPlanner.ScheduledReminder::wordId)
              .toList();
      List<UUID> secondCycle =
          schedule.events().stream()
              .skip(4)
              .map(ReminderPlanner.ScheduledReminder::wordId)
              .toList();
      assertThat(firstCycle).containsExactlyInAnyOrderElementsOf(words);
      assertThat(secondCycle).containsExactlyInAnyOrderElementsOf(words);
      if (!firstCycle.equals(secondCycle)) {
        sawDifferentSecondCycle = true;
      }
    }

    assertThat(sawDifferentSecondCycle).isTrue();
  }

  private static void assertChronological(ReminderPlanner.Schedule schedule) {
    Instant previous = Instant.MIN;
    for (ReminderPlanner.ScheduledReminder event : schedule.events()) {
      assertThat(event.at()).isAfterOrEqualTo(previous);
      previous = event.at();
    }
  }
}
