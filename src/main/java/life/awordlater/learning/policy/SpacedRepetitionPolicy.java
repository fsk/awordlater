package life.awordlater.learning.policy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import life.awordlater.learning.model.AssessmentResult;

public final class SpacedRepetitionPolicy {

  public static final String ALGORITHM_VERSION = "1";
  public static final int MAX_LEVEL = 7;
  public static final String FAILED_RETRY = "FAILED_RETRY";
  public static final String REVIEW = "REVIEW";
  private static final int[] INTERVAL_DAYS = {0, 1, 3, 7, 14, 30, 60, 90};
  private static final Duration FAILED_RETRY_DELAY = Duration.ofMinutes(10);

  private SpacedRepetitionPolicy() {}

  public static int intervalDays(int recallLevel) {
    if (recallLevel < 1 || recallLevel > MAX_LEVEL) {
      throw new IllegalArgumentException("recallLevel");
    }
    return INTERVAL_DAYS[recallLevel];
  }

  public static Schedule apply(
      int currentLevel, Instant nextReviewAt, AssessmentResult result, Instant now, ZoneId zone) {
    return apply(currentLevel, nextReviewAt, null, result, now, zone);
  }

  public static Schedule apply(
      int currentLevel,
      Instant nextReviewAt,
      String scheduledKind,
      AssessmentResult result,
      Instant now,
      ZoneId zone) {
    boolean early = nextReviewAt != null && now.isBefore(nextReviewAt);
    if (result == AssessmentResult.NOT_REMEMBERED) {
      return new Schedule(0, now.plus(FAILED_RETRY_DELAY), false, FAILED_RETRY);
    }
    if (early) {
      return new Schedule(currentLevel, nextReviewAt, true, scheduledKind);
    }
    int nextLevel = Math.min(MAX_LEVEL, currentLevel + 1);
    return new Schedule(
        nextLevel, plusLocalDays(now, intervalDays(nextLevel), zone), false, REVIEW);
  }

  public static Instant plusLocalDays(Instant now, int days, ZoneId zone) {
    ZonedDateTime local = now.atZone(zone);
    LocalDate date = local.toLocalDate().plusDays(days);
    LocalTime time = local.toLocalTime();
    return ZonedDateTime.of(date, time, zone).toInstant();
  }

  public record Schedule(
      int recallLevel, Instant nextReviewAt, boolean earlyPractice, String scheduledKind) {}
}
