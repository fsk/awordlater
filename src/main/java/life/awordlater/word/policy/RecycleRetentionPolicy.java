package life.awordlater.word.policy;

import java.time.Duration;
import java.time.Instant;

public final class RecycleRetentionPolicy {

  public static final Duration RETENTION = Duration.ofDays(30);

  private RecycleRetentionPolicy() {}

  public static Instant cutoff(Instant now) {
    return now.minus(RETENTION);
  }

  public static boolean expired(Instant deletedAt, Instant now) {
    return deletedAt != null && !now.isBefore(deletedAt.plus(RETENTION));
  }

  public static boolean restorable(Instant deletedAt, Instant now) {
    return deletedAt != null && now.isBefore(deletedAt.plus(RETENTION));
  }
}
