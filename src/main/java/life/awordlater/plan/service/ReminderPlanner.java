package life.awordlater.plan.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import org.springframework.stereotype.Component;

@Component
public class ReminderPlanner {

  private final RandomGenerator random;

  public ReminderPlanner() {
    this.random = null;
  }

  ReminderPlanner(RandomGenerator random) {
    this.random = random;
  }

  public Schedule plan(Instant start, int minutes, int count, List<UUID> wordIds, ZoneId zone) {
    List<UUID> deck = new ArrayList<>(wordIds);
    List<ScheduledReminder> events = new ArrayList<>();
    Map<LocalDate, Integer> remindersByDay = new TreeMap<>();
    long seconds = minutes * 60L;
    RandomGenerator rng = random();
    for (int index = 0; index < count; index++) {
      if (index % deck.size() == 0) {
        shuffle(deck, rng);
      }
      long offset = rng.nextLong(index * seconds / count, (index + 1) * seconds / count);
      Instant at = start.plusSeconds(offset);
      events.add(new ScheduledReminder(at, deck.get(index % deck.size())));
      remindersByDay.merge(at.atZone(zone).toLocalDate(), 1, Integer::sum);
    }
    return new Schedule(events, remindersByDay);
  }

  private RandomGenerator random() {
    return random == null ? ThreadLocalRandom.current() : random;
  }

  private static void shuffle(List<UUID> deck, RandomGenerator rng) {
    for (int index = deck.size(); index > 1; index--) {
      Collections.swap(deck, index - 1, rng.nextInt(index));
    }
  }

  public record ScheduledReminder(Instant at, UUID wordId) {}

  public record Schedule(List<ScheduledReminder> events, Map<LocalDate, Integer> remindersByDay) {
    public Schedule {
      events = List.copyOf(events);
      remindersByDay = Map.copyOf(remindersByDay);
    }
  }
}
