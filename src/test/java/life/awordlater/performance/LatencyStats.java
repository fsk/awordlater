package life.awordlater.performance;

import java.util.Arrays;

final class LatencyStats {

  private final long[] samplesNanos;

  LatencyStats(long[] samplesNanos) {
    this.samplesNanos = samplesNanos.clone();
    Arrays.sort(this.samplesNanos);
  }

  int samples() {
    return samplesNanos.length;
  }

  double p50Ms() {
    return percentileMs(0.50);
  }

  double p95Ms() {
    return percentileMs(0.95);
  }

  Double p99Ms() {
    if (samplesNanos.length < 100) {
      return null;
    }
    return percentileMs(0.99);
  }

  double minMs() {
    return samplesNanos[0] / 1_000_000.0;
  }

  double maxMs() {
    return samplesNanos[samplesNanos.length - 1] / 1_000_000.0;
  }

  private double percentileMs(double percentile) {
    int index =
        Math.min(samplesNanos.length - 1, (int) Math.ceil(percentile * samplesNanos.length) - 1);
    return samplesNanos[Math.max(index, 0)] / 1_000_000.0;
  }
}
