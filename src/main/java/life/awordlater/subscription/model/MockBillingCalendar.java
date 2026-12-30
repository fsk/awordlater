package life.awordlater.subscription.model;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Objects;

public final class MockBillingCalendar {

  private MockBillingCalendar() {}

  public static Instant firstPeriodEnd(SubscriptionPlan plan, Instant anchor) {
    return anniversary(anchor, monthsPerPeriod(plan));
  }

  public static Instant nextPeriodEnd(SubscriptionPlan plan, Instant anchor, Instant currentEnd) {
    Objects.requireNonNull(anchor, "anchor");
    Objects.requireNonNull(currentEnd, "currentEnd");
    int months = monthsPerPeriod(plan);
    int periods = 1;
    Instant candidate = anniversary(anchor, months);
    while (!candidate.isAfter(currentEnd)) {
      periods++;
      if (periods > 10_000) {
        throw new IllegalStateException("billing anniversary calculation exceeded safe bounds");
      }
      candidate = anniversary(anchor, Math.multiplyExact(periods, months));
    }
    return candidate;
  }

  public static int monthsPerPeriod(SubscriptionPlan plan) {
    return switch (plan) {
      case MONTHLY -> 1;
      case YEARLY -> 12;
      case LIFETIME -> throw new IllegalArgumentException("lifetime has no billing period");
    };
  }

  private static Instant anniversary(Instant anchor, int months) {
    ZonedDateTime utc = Objects.requireNonNull(anchor, "anchor").atZone(ZoneOffset.UTC);
    return utc.plusMonths(months).toInstant();
  }
}
