package life.awordlater.learning.policy;

import java.time.Instant;
import java.time.ZoneId;
import life.awordlater.learning.model.AssessmentResult;

public final class ReactivationPolicy {

  public static final String SCHEDULED_KIND = "REACTIVATION";

  private ReactivationPolicy() {}

  public static boolean pending(boolean reactivationPending) {
    return reactivationPending;
  }

  public static SpacedRepetitionPolicy.Schedule apply(
      int previousLevel, AssessmentResult result, Instant now, ZoneId zone) {
    if (result == AssessmentResult.NOT_REMEMBERED) {
      return SpacedRepetitionPolicy.apply(previousLevel, null, SCHEDULED_KIND, result, now, zone);
    }
    int level = previousLevel > 0 ? previousLevel : 1;
    return new SpacedRepetitionPolicy.Schedule(
        level,
        SpacedRepetitionPolicy.plusLocalDays(now, SpacedRepetitionPolicy.intervalDays(level), zone),
        false,
        SpacedRepetitionPolicy.REVIEW);
  }
}
