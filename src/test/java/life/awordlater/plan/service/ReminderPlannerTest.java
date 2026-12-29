package life.awordlater.plan.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ReminderPlannerTest {

  private static final Instant START = Instant.parse("2026-12-27T18:00:00Z");
  private static final List<UUID> NINE_WORDS =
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

  private final ReminderPlanner planner = new ReminderPlanner(new Random(1));

  @Test
  void createsOneEventPerRequestedReminderInsideTheWindow() {
    ReminderPlanner.Schedule schedule = planner.plan(START, 12, 10, NINE_WORDS, ZoneOffset.UTC);

    assertThat(schedule.events()).hasSize(10);
    assertThat(schedule.events())
        .allMatch(
            event ->
                !event.at().isBefore(START) && event.at().isBefore(START.plusSeconds(12 * 60L)));
    Set<UUID> firstNine =
        schedule.events().stream()
            .limit(9)
            .map(ReminderPlanner.ScheduledReminder::wordId)
            .collect(Collectors.toSet());
    assertThat(firstNine).hasSize(9);
    assertThat(schedule.remindersByDay().values().stream().mapToInt(Integer::intValue).sum())
        .isEqualTo(10);
    assertChronological(schedule);
    assertIntervalBoundaries(schedule, START, 12, 10);
  }

  @Test
  void singleWordDictionaryRepeatsTheSameWord() {
    UUID word = UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000001");

    ReminderPlanner.Schedule schedule = planner.plan(START, 10, 4, List.of(word), ZoneOffset.UTC);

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

    ReminderPlanner.Schedule schedule = planner.plan(START, 8, 5, words, ZoneOffset.UTC);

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
  void eachDeckCycleIsAPermutationAndSeededPlansAreIdentical() {
    List<UUID> words =
        List.of(
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000001"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000002"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000003"),
            UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000004"));
    ReminderPlanner first = new ReminderPlanner(new Random(7));
    ReminderPlanner second = new ReminderPlanner(new Random(7));

    ReminderPlanner.Schedule left = first.plan(START, 8, 8, words, ZoneOffset.UTC);
    ReminderPlanner.Schedule right = second.plan(START, 8, 8, words, ZoneOffset.UTC);

    List<UUID> firstCycle =
        left.events().stream().limit(4).map(ReminderPlanner.ScheduledReminder::wordId).toList();
    List<UUID> secondCycle =
        left.events().stream().skip(4).map(ReminderPlanner.ScheduledReminder::wordId).toList();
    assertThat(firstCycle).containsExactlyInAnyOrderElementsOf(words);
    assertThat(secondCycle).containsExactlyInAnyOrderElementsOf(words);
    assertThat(firstCycle).isEqualTo(expectedShuffle(words, 7, 0));
    assertThat(secondCycle).isEqualTo(expectedShuffle(words, 7, 1));
    assertThat(left.events()).isEqualTo(right.events());
    assertThat(left.remindersByDay()).isEqualTo(right.remindersByDay());
  }

  @Test
  void minimumAndMaximumSupportedDurationsStayInsideTheWindow() {
    UUID word = UUID.fromString("0193f0c2-7c3a-7b1e-9f00-000000000001");

    ReminderPlanner.Schedule minimum = planner.plan(START, 1, 1, List.of(word), ZoneOffset.UTC);
    ReminderPlanner.Schedule maximum =
        new ReminderPlanner(new Random(3)).plan(START, 1440, 1440, NINE_WORDS, ZoneOffset.UTC);

    assertThat(minimum.events()).hasSize(1);
    assertThat(minimum.events().getFirst().at())
        .isAfterOrEqualTo(START)
        .isBefore(START.plusSeconds(60));
    assertThat(maximum.events()).hasSize(1440);
    assertThat(maximum.events().getLast().at()).isBefore(START.plusSeconds(1440 * 60L));
    assertChronological(maximum);
    assertIntervalBoundaries(maximum, START, 1440, 1440);
  }

  @Test
  void productionPlannerStillUsesIndependentRandomSources() {
    ReminderPlanner production = new ReminderPlanner();

    ReminderPlanner.Schedule schedule = production.plan(START, 12, 10, NINE_WORDS, ZoneOffset.UTC);

    assertThat(schedule.events()).hasSize(10);
    assertChronological(schedule);
  }

  private static List<UUID> expectedShuffle(List<UUID> words, long seed, int cycle) {
    List<UUID> deck = new java.util.ArrayList<>(words);
    Random random = new Random(seed);
    for (int current = 0; current <= cycle; current++) {
      for (int index = deck.size(); index > 1; index--) {
        java.util.Collections.swap(deck, index - 1, random.nextInt(index));
      }
      if (current < cycle) {
        for (int index = 0; index < words.size(); index++) {
          random.nextLong(index * 8L * 60L / 8L, (index + 1) * 8L * 60L / 8L);
        }
      }
    }
    return deck;
  }

  private static void assertIntervalBoundaries(
      ReminderPlanner.Schedule schedule, Instant start, int minutes, int count) {
    long seconds = minutes * 60L;
    for (int index = 0; index < schedule.events().size(); index++) {
      Instant at = schedule.events().get(index).at();
      Instant lower = start.plusSeconds(index * seconds / count);
      Instant upper = start.plusSeconds((index + 1) * seconds / count);
      assertThat(at).isAfterOrEqualTo(lower).isBefore(upper);
    }
  }

  private static void assertChronological(ReminderPlanner.Schedule schedule) {
    Instant previous = Instant.MIN;
    for (ReminderPlanner.ScheduledReminder event : schedule.events()) {
      assertThat(event.at()).isAfterOrEqualTo(previous);
      previous = event.at();
    }
  }
}
