package life.awordlater.learning.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneOffset;
import life.awordlater.learning.model.AssessmentResult;
import org.junit.jupiter.api.Test;

class ReactivationPolicyTest {

  @Test
  void rememberedWithoutPreviousLevelStartsAtLevelOne() {
    Instant now = Instant.parse("2026-06-01T08:00:00Z");
    var schedule = ReactivationPolicy.apply(0, AssessmentResult.REMEMBERED, now, ZoneOffset.UTC);
    assertThat(schedule.recallLevel()).isEqualTo(1);
    assertThat(schedule.nextReviewAt())
        .isEqualTo(SpacedRepetitionPolicy.plusLocalDays(now, 1, ZoneOffset.UTC));
    assertThat(schedule.scheduledKind()).isEqualTo(SpacedRepetitionPolicy.REVIEW);
  }

  @Test
  void rememberedPreservesPreviousPositiveLevel() {
    Instant now = Instant.parse("2026-06-01T08:00:00Z");
    var schedule = ReactivationPolicy.apply(5, AssessmentResult.REMEMBERED, now, ZoneOffset.UTC);
    assertThat(schedule.recallLevel()).isEqualTo(5);
    assertThat(schedule.nextReviewAt())
        .isEqualTo(SpacedRepetitionPolicy.plusLocalDays(now, 30, ZoneOffset.UTC));
  }

  @Test
  void forgottenResetsLevelAndSchedulesTenMinuteRetry() {
    Instant now = Instant.parse("2026-06-01T08:00:00Z");
    var schedule =
        ReactivationPolicy.apply(5, AssessmentResult.NOT_REMEMBERED, now, ZoneOffset.UTC);
    assertThat(schedule.recallLevel()).isZero();
    assertThat(schedule.nextReviewAt()).isEqualTo(now.plusSeconds(600));
    assertThat(schedule.scheduledKind()).isEqualTo(SpacedRepetitionPolicy.FAILED_RETRY);
  }

  @Test
  void pendingFlagIsExplicit() {
    assertThat(ReactivationPolicy.pending(true)).isTrue();
    assertThat(ReactivationPolicy.pending(false)).isFalse();
  }
}
