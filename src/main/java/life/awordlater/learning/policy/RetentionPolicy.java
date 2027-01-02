package life.awordlater.learning.policy;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import life.awordlater.learning.model.AssessmentResult;

public final class RetentionPolicy {

  public static final String ALGORITHM_VERSION = "1";
  private static final Duration FAILED_RETRY = Duration.ofMinutes(10);

  private RetentionPolicy() {}

  public static Instant firstCheckAt(Instant learnedAt, ZoneId zone) {
    return SpacedRepetitionPolicy.plusLocalDays(learnedAt, 30, zone);
  }

  public static int intervalDaysAfterSuccess(int currentStage) {
    if (currentStage < 0) {
      throw new IllegalArgumentException("retentionStage");
    }
    if (currentStage == 0) {
      return 60;
    }
    return 90;
  }

  public static RetentionSchedule succeed(int currentStage, Instant assessedAt, ZoneId zone) {
    int nextStage = currentStage + 1;
    Instant next =
        SpacedRepetitionPolicy.plusLocalDays(
            assessedAt, intervalDaysAfterSuccess(currentStage), zone);
    return new RetentionSchedule(nextStage, next, assessedAt, true, false);
  }

  public static RetentionFailure fail(Instant assessedAt) {
    return new RetentionFailure(0, assessedAt.plus(FAILED_RETRY), assessedAt);
  }

  public static boolean due(Instant nextRetentionAt, Instant now) {
    return nextRetentionAt != null && !now.isBefore(nextRetentionAt);
  }

  public static boolean skipDoesNotFail(AssessmentResult result) {
    return result == null;
  }

  public record RetentionSchedule(
      int stage,
      Instant nextRetentionAt,
      Instant lastRetentionAt,
      boolean remainsLearned,
      boolean failed) {}

  public record RetentionFailure(int recallLevel, Instant nextReviewAt, Instant failedAt) {}
}
