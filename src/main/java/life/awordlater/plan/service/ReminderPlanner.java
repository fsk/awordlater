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
import org.springframework.stereotype.Component;

@Component
public class ReminderPlanner {

  public Schedule plan(Instant start, int minutes, int count, List<UUID> wordIds, ZoneId zone) {
    List<UUID> deck = new ArrayList<>(wordIds);
    List<ScheduledReminder> events = new ArrayList<>();
    Map<LocalDate, Integer> remindersByDay = new TreeMap<>();
    long seconds = minutes * 60L;
    for (int index = 0; index < count; index++) {
      if (index % deck.size() == 0) {
        Collections.shuffle(deck);
      }
      long offset =
          ThreadLocalRandom.current()
              .nextLong(index * seconds / count, (index + 1) * seconds / count);
      Instant at = start.plusSeconds(offset);
      events.add(new ScheduledReminder(at, deck.get(index % deck.size())));
      remindersByDay.merge(at.atZone(zone).toLocalDate(), 1, Integer::sum);
    }
    return new Schedule(events, remindersByDay);
  }

  public record ScheduledReminder(Instant at, UUID wordId) {}

  public record Schedule(List<ScheduledReminder> events, Map<LocalDate, Integer> remindersByDay) {
    public Schedule {
      events = List.copyOf(events);
      remindersByDay = Map.copyOf(remindersByDay);
    }
  }
}
