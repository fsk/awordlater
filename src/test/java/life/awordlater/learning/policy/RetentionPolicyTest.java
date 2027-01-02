package life.awordlater.learning.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class RetentionPolicyTest {

  private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");

  @Test
  void firstCheckIsThirtyLocalDaysAfterLearnedAt() {
    Instant learned = Instant.parse("2026-01-01T07:00:00Z");
    Instant due = RetentionPolicy.firstCheckAt(learned, ISTANBUL);
    assertThat(due).isEqualTo(SpacedRepetitionPolicy.plusLocalDays(learned, 30, ISTANBUL));
    assertThat(RetentionPolicy.due(due, due.minusMillis(1))).isFalse();
    assertThat(RetentionPolicy.due(due, due)).isTrue();
  }

  @Test
  void successfulChecksAdvanceThroughSixtyThenNinetyDays() {
    Instant first = Instant.parse("2026-02-01T07:00:00Z");
    var stage1 = RetentionPolicy.succeed(0, first, ISTANBUL);
    assertThat(stage1.stage()).isEqualTo(1);
    assertThat(stage1.nextRetentionAt())
        .isEqualTo(SpacedRepetitionPolicy.plusLocalDays(first, 60, ISTANBUL));
    var stage2 = RetentionPolicy.succeed(1, stage1.nextRetentionAt(), ISTANBUL);
    assertThat(stage2.stage()).isEqualTo(2);
    assertThat(stage2.nextRetentionAt())
        .isEqualTo(SpacedRepetitionPolicy.plusLocalDays(stage1.nextRetentionAt(), 90, ISTANBUL));
    var stage3 = RetentionPolicy.succeed(2, stage2.nextRetentionAt(), ISTANBUL);
    assertThat(stage3.nextRetentionAt())
        .isEqualTo(SpacedRepetitionPolicy.plusLocalDays(stage2.nextRetentionAt(), 90, ISTANBUL));
  }

  @Test
  void failureResetsRecallAndSchedulesTenMinuteRetry() {
    Instant now = Instant.parse("2026-06-01T08:00:00Z");
    var failure = RetentionPolicy.fail(now);
    assertThat(failure.recallLevel()).isZero();
    assertThat(failure.nextReviewAt()).isEqualTo(now.plusSeconds(600));
  }

  @Test
  void skipIsNotAFailedRetentionAssessment() {
    assertThat(RetentionPolicy.skipDoesNotFail(null)).isTrue();
    assertThat(
            RetentionPolicy.skipDoesNotFail(
                life.awordlater.learning.model.AssessmentResult.REMEMBERED))
        .isFalse();
    assertThat(
            RetentionPolicy.skipDoesNotFail(
                life.awordlater.learning.model.AssessmentResult.NOT_REMEMBERED))
        .isFalse();
  }

  @Test
  void localWallClockSurvivesDst() {
    ZoneId berlin = ZoneId.of("Europe/Berlin");
    Instant learned = Instant.parse("2026-03-01T09:00:00Z");
    Instant due = RetentionPolicy.firstCheckAt(learned, berlin);
    assertThat(due.atZone(berlin).toLocalTime()).isEqualTo(learned.atZone(berlin).toLocalTime());
    ZoneId newYork = ZoneId.of("America/New_York");
    Instant yorkLearned = Instant.parse("2026-03-01T15:00:00Z");
    Instant yorkDue = RetentionPolicy.firstCheckAt(yorkLearned, newYork);
    assertThat(yorkDue.atZone(newYork).toLocalTime())
        .isEqualTo(yorkLearned.atZone(newYork).toLocalTime());
  }
}
