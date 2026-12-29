package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class WorkloadStatsTest {

  @Test
  void allSuccessfulSamplesUseMeasuredLatency() {
    WorkloadStats stats =
        new WorkloadStats(
            List.of(RequestResult.success(2_000_000L), RequestResult.success(4_000_000L)),
            1_000_000_000L);

    assertThat(stats.successful()).isEqualTo(2);
    assertThat(stats.successfulLatency().p50Ms()).isEqualTo(2.0);
    assertThat(stats.successfulPerSecond()).isEqualTo(2.0);
    assertThat(stats.attemptedPerSecond()).isEqualTo(2.0);
  }

  @Test
  void mixedSuccessAndRejectionKeepsRejectionOutOfSuccessfulPercentiles() {
    WorkloadStats stats =
        new WorkloadStats(
            List.of(
                RequestResult.success(10_000_000L),
                RequestResult.rejection(
                    WorkloadOutcome.EXPECTED_QUOTA_REJECTION, 1_000_000L, "DAILY_LIMIT_EXCEEDED")),
            1_000_000_000L);

    assertThat(stats.successful()).isEqualTo(1);
    assertThat(stats.expectedRejections()).isEqualTo(1);
    assertThat(stats.successfulLatency().p50Ms()).isEqualTo(10.0);
    assertThat(stats.rejectionLatency().p50Ms()).isEqualTo(1.0);
    assertThat(stats.successfulPerSecond()).isEqualTo(1.0);
    assertThat(stats.attemptedPerSecond()).isEqualTo(2.0);
  }

  @Test
  void mixedSuccessAndFailureNeverTreatsFailureAsZeroLatencySuccess() {
    WorkloadStats stats =
        new WorkloadStats(
            List.of(
                RequestResult.success(8_000_000L),
                RequestResult.unexpected(3_000_000L, "IllegalStateException")),
            1_000_000_000L);

    assertThat(stats.successfulLatency().samples()).isEqualTo(1);
    assertThat(stats.successfulLatency().minMs()).isEqualTo(8.0);
    assertThat(stats.failedLatency().minMs()).isEqualTo(3.0);
    assertThat(stats.successfulPerSecond()).isEqualTo(1.0);
    assertThat(stats.hasUnexpectedProblems()).isTrue();
  }

  @Test
  void allFailedSamplesLeaveSuccessfulLatencyEmpty() {
    WorkloadStats stats =
        new WorkloadStats(
            List.of(
                RequestResult.unexpected(5_000_000L, "boom"),
                RequestResult.unexpected(7_000_000L, "boom")),
            1_000_000_000L);

    assertThat(stats.successful()).isZero();
    assertThat(stats.successfulLatency().empty()).isTrue();
    assertThat(stats.successfulLatency().p50Ms()).isNull();
    assertThat(stats.successfulPerSecond()).isEqualTo(0.0);
    assertThat(stats.errorPercentage()).isEqualTo(100.0);
  }

  @Test
  void allRejectedSamplesLeaveSuccessfulLatencyEmpty() {
    WorkloadStats stats =
        new WorkloadStats(
            List.of(
                RequestResult.rejection(
                    WorkloadOutcome.EXPECTED_QUOTA_REJECTION, 2_000_000L, "quota"),
                RequestResult.rejection(WorkloadOutcome.EXPECTED_CONFLICT, 3_000_000L, "conflict")),
            1_000_000_000L);

    assertThat(stats.successful()).isZero();
    assertThat(stats.expectedRejections()).isEqualTo(2);
    assertThat(stats.successfulLatency().empty()).isTrue();
    assertThat(stats.rejectionLatency().samples()).isEqualTo(2);
    assertThat(stats.hasUnexpectedProblems()).isFalse();
  }

  @Test
  void timeoutHandlingDoesNotInventElapsedTime() {
    WorkloadStats stats =
        new WorkloadStats(List.of(RequestResult.timeout(null, "task timeout")), 500_000_000L);

    assertThat(stats.timeouts()).isEqualTo(1);
    assertThat(stats.failedLatency().empty()).isTrue();
    assertThat(stats.successfulLatency().p50Ms()).isNull();
    assertThat(stats.attemptedPerSecond()).isEqualTo(2.0);
  }

  @Test
  void throughputUsesTheSameWallClockDuration() {
    WorkloadStats stats =
        new WorkloadStats(
            List.of(
                RequestResult.success(1_000_000L),
                RequestResult.rejection(
                    WorkloadOutcome.EXPECTED_QUOTA_REJECTION, 1_000_000L, "quota"),
                RequestResult.unexpected(1_000_000L, "fail")),
            2_000_000_000L);

    assertThat(stats.attemptedPerSecond()).isEqualTo(1.5);
    assertThat(stats.successfulPerSecond()).isEqualTo(0.5);
  }

  @Test
  void unsuccessfulSamplesNeverImproveSuccessfulLatency() {
    WorkloadStats onlySuccess =
        new WorkloadStats(List.of(RequestResult.success(9_000_000L)), 1_000_000_000L);
    WorkloadStats mixed =
        new WorkloadStats(
            List.of(
                RequestResult.success(9_000_000L),
                RequestResult.unexpected(1L, "fail"),
                RequestResult.timeout(1L, "timeout")),
            1_000_000_000L);

    assertThat(mixed.successfulLatency().p50Ms())
        .isEqualTo(onlySuccess.successfulLatency().p50Ms());
    assertThat(mixed.successfulLatency().minMs()).isEqualTo(9.0);
  }

  @Test
  void emptyWorkloadReportsNullThroughputWhenDurationIsMissing() {
    WorkloadStats stats = new WorkloadStats(List.of(), 0);

    assertThat(stats.attempted()).isZero();
    assertThat(stats.successfulLatency().empty()).isTrue();
    assertThat(stats.attemptedPerSecond()).isNull();
    assertThat(stats.successfulPerSecond()).isNull();
  }
}
