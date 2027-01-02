package life.awordlater.learning.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import life.awordlater.learning.model.AssessmentResult;
import org.junit.jupiter.api.Test;

class SpacedRepetitionPolicyTest {

  private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");

  @Test
  void successfulRecallAdvancesThroughTheApprovedIntervals() {
    Instant now = Instant.parse("2026-03-01T10:00:00Z");
    int level = 0;
    Instant next = null;
    int[] days = {1, 3, 7, 14, 30, 60, 90};
    for (int expectedDays : days) {
      var schedule =
          SpacedRepetitionPolicy.apply(level, next, AssessmentResult.REMEMBERED, now, ISTANBUL);
      assertThat(schedule.recallLevel()).isEqualTo(level + 1);
      assertThat(schedule.nextReviewAt())
          .isEqualTo(SpacedRepetitionPolicy.plusLocalDays(now, expectedDays, ISTANBUL));
      assertThat(schedule.earlyPractice()).isFalse();
      level = schedule.recallLevel();
      next = schedule.nextReviewAt();
      now = next;
    }
    var capped = SpacedRepetitionPolicy.apply(7, next, AssessmentResult.REMEMBERED, now, ISTANBUL);
    assertThat(capped.recallLevel()).isEqualTo(7);
    assertThat(capped.nextReviewAt())
        .isEqualTo(SpacedRepetitionPolicy.plusLocalDays(now, 90, ISTANBUL));
  }

  @Test
  void failedRecallResetsLevelAndSchedulesTenMinuteRetry() {
    Instant now = Instant.parse("2026-06-01T08:00:00Z");
    var schedule =
        SpacedRepetitionPolicy.apply(
            4, now.minusSeconds(60), AssessmentResult.NOT_REMEMBERED, now, ISTANBUL);
    assertThat(schedule.recallLevel()).isZero();
    assertThat(schedule.nextReviewAt()).isEqualTo(now.plusSeconds(600));
    assertThat(schedule.scheduledKind()).isEqualTo(SpacedRepetitionPolicy.FAILED_RETRY);
  }

  @Test
  void earlyRememberedPreservesFailedRetrySchedule() {
    Instant failedAt = Instant.parse("2026-06-01T10:00:00Z");
    Instant retryAt = failedAt.plusSeconds(600);
    Instant early = failedAt.plusSeconds(300);
    var schedule =
        SpacedRepetitionPolicy.apply(
            0,
            retryAt,
            SpacedRepetitionPolicy.FAILED_RETRY,
            AssessmentResult.REMEMBERED,
            early,
            ISTANBUL);
    assertThat(schedule.earlyPractice()).isTrue();
    assertThat(schedule.nextReviewAt()).isEqualTo(retryAt);
    assertThat(schedule.scheduledKind()).isEqualTo(SpacedRepetitionPolicy.FAILED_RETRY);
  }

  @Test
  void earlyPracticeDoesNotAdvanceRecallLevel() {
    Instant now = Instant.parse("2026-06-01T08:00:00Z");
    Instant due = now.plusSeconds(3_600);
    var schedule = SpacedRepetitionPolicy.apply(3, due, AssessmentResult.REMEMBERED, now, ISTANBUL);
    assertThat(schedule.earlyPractice()).isTrue();
    assertThat(schedule.recallLevel()).isEqualTo(3);
    assertThat(schedule.nextReviewAt()).isEqualTo(due);
  }

  @Test
  void dueBoundaryIsInclusiveForAdvancement() {
    Instant due = Instant.parse("2026-06-01T08:00:00Z");
    var before =
        SpacedRepetitionPolicy.apply(
            1, due, AssessmentResult.REMEMBERED, due.minusMillis(1), ISTANBUL);
    var exact = SpacedRepetitionPolicy.apply(1, due, AssessmentResult.REMEMBERED, due, ISTANBUL);
    assertThat(before.earlyPractice()).isTrue();
    assertThat(exact.earlyPractice()).isFalse();
    assertThat(exact.recallLevel()).isEqualTo(2);
  }

  @Test
  void utcAndIstanbulKeepLocalWallClockAndLeapDayAdvances() {
    Instant utc = Instant.parse("2024-02-28T21:00:00Z");
    Instant nextUtc = SpacedRepetitionPolicy.plusLocalDays(utc, 1, ZoneId.of("UTC"));
    assertThat(nextUtc).isEqualTo(Instant.parse("2024-02-29T21:00:00Z"));
    Instant istanbul = Instant.parse("2026-01-01T07:30:00Z");
    Instant nextIstanbul = SpacedRepetitionPolicy.plusLocalDays(istanbul, 3, ISTANBUL);
    assertThat(nextIstanbul.atZone(ISTANBUL).toLocalTime().toString()).isEqualTo("10:30");
  }

  @Test
  void localWallClockIsPreservedAcrossDstForwardAndBackward() {
    ZoneId newYork = ZoneId.of("America/New_York");
    Instant beforeForward = Instant.parse("2026-03-07T15:00:00Z");
    Instant afterForward = SpacedRepetitionPolicy.plusLocalDays(beforeForward, 1, newYork);
    assertThat(afterForward.atZone(newYork).toLocalTime().toString()).isEqualTo("10:00");

    Instant beforeBackward = Instant.parse("2026-10-31T14:00:00Z");
    Instant afterBackward = SpacedRepetitionPolicy.plusLocalDays(beforeBackward, 1, newYork);
    assertThat(afterBackward.atZone(newYork).toLocalTime().toString()).isEqualTo("10:00");
  }
}
