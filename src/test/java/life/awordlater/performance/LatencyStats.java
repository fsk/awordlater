package life.awordlater.performance;

import java.util.Arrays;

final class LatencyStats {

  static final String PERCENTILE_METHOD =
      "nearest-rank: index = min(n-1, max(0, ceil(p * n) - 1)) on sorted nanosecond samples";

  private final long[] samplesNanos;

  LatencyStats(long[] samplesNanos) {
    this.samplesNanos = samplesNanos.clone();
    Arrays.sort(this.samplesNanos);
  }

  boolean empty() {
    return samplesNanos.length == 0;
  }

  int samples() {
    return samplesNanos.length;
  }

  Double minMs() {
    return empty() ? null : nanosToMs(samplesNanos[0]);
  }

  Double maxMs() {
    return empty() ? null : nanosToMs(samplesNanos[samplesNanos.length - 1]);
  }

  Double meanMs() {
    if (empty()) {
      return null;
    }
    double sum = 0;
    for (long sample : samplesNanos) {
      sum += sample;
    }
    return nanosToMs(sum / samplesNanos.length);
  }

  Double stdDevMs() {
    if (samplesNanos.length < 2) {
      return null;
    }
    double meanNanos = 0;
    for (long sample : samplesNanos) {
      meanNanos += sample;
    }
    meanNanos /= samplesNanos.length;
    double variance = 0;
    for (long sample : samplesNanos) {
      double delta = sample - meanNanos;
      variance += delta * delta;
    }
    variance /= samplesNanos.length - 1;
    return nanosToMs(Math.sqrt(variance));
  }

  Double p50Ms() {
    return percentileMs(0.50);
  }

  Double p95Ms() {
    if (samplesNanos.length < 20) {
      return null;
    }
    return percentileMs(0.95);
  }

  Double p99Ms() {
    if (samplesNanos.length < 100) {
      return null;
    }
    return percentileMs(0.99);
  }

  private Double percentileMs(double percentile) {
    if (empty()) {
      return null;
    }
    int index =
        Math.min(samplesNanos.length - 1, (int) Math.ceil(percentile * samplesNanos.length) - 1);
    return nanosToMs(samplesNanos[Math.max(index, 0)]);
  }

  private static double nanosToMs(double nanos) {
    return nanos / 1_000_000.0;
  }
}
