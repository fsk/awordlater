package life.awordlater.performance;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class RepeatedMeasurements {

  private RepeatedMeasurements() {}

  static Map<String, Object> measure(String name, int warmup, int samples, TimedCall call) {
    List<RequestResult> warmupResults = run(warmup, call);
    failIfUnexpected(name + " warmup", warmupResults);
    List<RequestResult> measured = run(samples, call);
    failIfUnexpected(name, measured);
    WorkloadStats stats = new WorkloadStats(measured, 0);
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("scenario", name);
    report.put("warmupCount", warmup);
    report.put("measuredSamples", samples);
    report.put("successfulSampleCount", stats.successful());
    report.putAll(WorkloadStats.latencyReport(stats.successfulLatency()));
    report.put("percentileMethod", LatencyStats.PERCENTILE_METHOD);
    return report;
  }

  static void warmup(int warmup, TimedCall call) {
    failIfUnexpected("warmup", run(warmup, call));
  }

  private static List<RequestResult> run(int count, TimedCall call) {
    List<RequestResult> results = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      results.add(
          ConcurrentWorkloadRunner.execute(
              () -> {
                call.run();
                return null;
              }));
    }
    return results;
  }

  private static void failIfUnexpected(String name, List<RequestResult> results) {
    WorkloadStats stats = new WorkloadStats(results, 1);
    if (stats.hasUnexpectedProblems()) {
      throw new IllegalStateException(name + " failed: " + stats.errorSummaries());
    }
    if (stats.successful() != results.size()) {
      throw new IllegalStateException(name + " produced non-success outcomes: " + stats.toReport());
    }
  }

  @FunctionalInterface
  interface TimedCall {
    void run() throws Exception;
  }
}
