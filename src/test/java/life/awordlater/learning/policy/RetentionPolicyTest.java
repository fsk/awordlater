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
    assertLocalWallClock("Europe/Istanbul", "2026-03-01T09:00:00Z");
    assertLocalWallClock("Europe/Berlin", "2026-03-01T09:00:00Z");
    assertLocalWallClock("America/New_York", "2026-03-01T15:00:00Z");
    assertLocalWallClock("UTC", "2026-03-01T09:00:00Z");
    assertLocalWallClock("Asia/Kathmandu", "2026-03-01T09:00:00Z");
  }

  @Test
  void springForwardAndFallBackKeepTheLocalClock() {
    ZoneId berlin = ZoneId.of("Europe/Berlin");
    Instant beforeSpring = Instant.parse("2026-03-28T09:30:00Z");
    Instant afterSpring = RetentionPolicy.firstCheckAt(beforeSpring, berlin);
    assertThat(afterSpring.atZone(berlin).toLocalTime())
        .isEqualTo(beforeSpring.atZone(berlin).toLocalTime());
    Instant beforeFall = Instant.parse("2026-10-24T09:30:00Z");
    Instant afterFall = RetentionPolicy.firstCheckAt(beforeFall, berlin);
    assertThat(afterFall.atZone(berlin).toLocalTime())
        .isEqualTo(beforeFall.atZone(berlin).toLocalTime());
    ZoneId york = ZoneId.of("America/New_York");
    Instant yorkSpring = Instant.parse("2026-03-07T15:30:00Z");
    assertThat(RetentionPolicy.firstCheckAt(yorkSpring, york).atZone(york).toLocalTime())
        .isEqualTo(yorkSpring.atZone(york).toLocalTime());
    Instant yorkFall = Instant.parse("2026-10-31T14:30:00Z");
    assertThat(RetentionPolicy.firstCheckAt(yorkFall, york).atZone(york).toLocalTime())
        .isEqualTo(yorkFall.atZone(york).toLocalTime());
  }

  private static void assertLocalWallClock(String zoneId, String learnedAt) {
    ZoneId zone = ZoneId.of(zoneId);
    Instant learned = Instant.parse(learnedAt);
    Instant due = RetentionPolicy.firstCheckAt(learned, zone);
    assertThat(due.atZone(zone).toLocalTime()).isEqualTo(learned.atZone(zone).toLocalTime());
    assertThat(due.atZone(zone).toLocalDate())
        .isEqualTo(learned.atZone(zone).toLocalDate().plusDays(30));
  }
}
