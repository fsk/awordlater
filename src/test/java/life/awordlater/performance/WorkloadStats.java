package life.awordlater.performance;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class WorkloadStats {

  private final List<RequestResult> results;
  private final long wallClockNanos;

  WorkloadStats(List<RequestResult> results, long wallClockNanos) {
    this.results = List.copyOf(results);
    this.wallClockNanos = wallClockNanos;
  }

  int attempted() {
    return results.size();
  }

  int successful() {
    return count(WorkloadOutcome.SUCCESS);
  }

  int expectedRejections() {
    return count(WorkloadOutcome.EXPECTED_QUOTA_REJECTION)
        + count(WorkloadOutcome.EXPECTED_CONFLICT);
  }

  int unexpectedFailures() {
    return count(WorkloadOutcome.UNEXPECTED_FAILURE);
  }

  int timeouts() {
    return count(WorkloadOutcome.TIMEOUT);
  }

  double errorPercentage() {
    if (results.isEmpty()) {
      return 0;
    }
    return (unexpectedFailures() + timeouts()) * 100.0 / results.size();
  }

  Double attemptedPerSecond() {
    return throughput(attempted());
  }

  Double successfulPerSecond() {
    return throughput(successful());
  }

  LatencyStats successfulLatency() {
    return latency(RequestResult::successful);
  }

  LatencyStats rejectionLatency() {
    return latency(RequestResult::expectedRejection);
  }

  LatencyStats failedLatency() {
    return latency(RequestResult::failed);
  }

  List<String> errorSummaries() {
    List<String> summaries = new ArrayList<>();
    for (RequestResult result : results) {
      if (result.errorSummary() != null && !summaries.contains(result.errorSummary())) {
        summaries.add(result.errorSummary());
      }
    }
    return summaries;
  }

  boolean hasUnexpectedProblems() {
    return unexpectedFailures() > 0 || timeouts() > 0;
  }

  Map<String, Object> toReport() {
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("attemptedRequests", attempted());
    report.put("successfulRequests", successful());
    report.put("expectedRejections", expectedRejections());
    report.put("unexpectedFailures", unexpectedFailures());
    report.put("timeouts", timeouts());
    report.put("errorPercentage", errorPercentage());
    report.put("attemptedRequestsPerSecond", attemptedPerSecond());
    report.put("successfulRequestsPerSecond", successfulPerSecond());
    report.put("wallClockMs", wallClockNanos / 1_000_000.0);
    report.put("successfulLatency", latencyReport(successfulLatency()));
    report.put("rejectionLatency", latencyReport(rejectionLatency()));
    report.put("failedLatency", latencyReport(failedLatency()));
    report.put("errorSummaries", errorSummaries());
    report.put("percentileMethod", LatencyStats.PERCENTILE_METHOD);
    return report;
  }

  static Map<String, Object> latencyReport(LatencyStats stats) {
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("sampleCount", stats.samples());
    report.put("empty", stats.empty());
    report.put("minMs", stats.minMs());
    report.put("maxMs", stats.maxMs());
    report.put("meanMs", stats.meanMs());
    report.put("stdDevMs", stats.stdDevMs());
    report.put("p50Ms", stats.p50Ms());
    report.put("p95Ms", stats.p95Ms());
    report.put("p99Ms", stats.p99Ms());
    return report;
  }

  private int count(WorkloadOutcome outcome) {
    int total = 0;
    for (RequestResult result : results) {
      if (result.outcome() == outcome) {
        total++;
      }
    }
    return total;
  }

  private LatencyStats latency(java.util.function.Predicate<RequestResult> predicate) {
    List<Long> samples = new ArrayList<>();
    for (RequestResult result : results) {
      if (predicate.test(result) && result.elapsedNanos() != null) {
        samples.add(result.elapsedNanos());
      }
    }
    long[] values = new long[samples.size()];
    for (int i = 0; i < samples.size(); i++) {
      values[i] = samples.get(i);
    }
    return new LatencyStats(values);
  }

  private Double throughput(int count) {
    if (wallClockNanos <= 0) {
      return null;
    }
    return count / (wallClockNanos / 1_000_000_000.0);
  }
}
