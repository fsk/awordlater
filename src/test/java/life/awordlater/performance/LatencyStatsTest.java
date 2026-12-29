package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LatencyStatsTest {

  @Test
  void emptySamplesDoNotEmitZeroOrNaNPercentiles() {
    LatencyStats stats = new LatencyStats(new long[0]);

    assertThat(stats.empty()).isTrue();
    assertThat(stats.samples()).isZero();
    assertThat(stats.minMs()).isNull();
    assertThat(stats.maxMs()).isNull();
    assertThat(stats.meanMs()).isNull();
    assertThat(stats.stdDevMs()).isNull();
    assertThat(stats.p50Ms()).isNull();
    assertThat(stats.p95Ms()).isNull();
    assertThat(stats.p99Ms()).isNull();
  }

  @Test
  void percentilesUseNearestRankOnSuccessfulSamplesOnly() {
    long[] samples = new long[100];
    for (int i = 0; i < 100; i++) {
      samples[i] = (i + 1) * 1_000_000L;
    }
    LatencyStats stats = new LatencyStats(samples);

    assertThat(stats.p50Ms()).isEqualTo(50.0);
    assertThat(stats.p95Ms()).isEqualTo(95.0);
    assertThat(stats.p99Ms()).isEqualTo(99.0);
    assertThat(stats.minMs()).isEqualTo(1.0);
    assertThat(stats.maxMs()).isEqualTo(100.0);
    assertThat(stats.meanMs()).isEqualTo(50.5);
  }

  @Test
  void p95AndP99StayUnreportedWhenSampleCountsAreTooSmall() {
    LatencyStats stats = new LatencyStats(new long[] {1_000_000L, 2_000_000L, 3_000_000L});

    assertThat(stats.p50Ms()).isEqualTo(2.0);
    assertThat(stats.p95Ms()).isNull();
    assertThat(stats.p99Ms()).isNull();
  }
}
