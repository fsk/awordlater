package life.awordlater.performance;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

final class RepeatedMeasurements {

  private RepeatedMeasurements() {}

  static Map<String, Object> measure(String name, int warmup, int samples, TimedCall call) {
    AtomicInteger invocations = new AtomicInteger();
    TimedCall counted =
        () -> {
          invocations.incrementAndGet();
          call.run();
        };
    List<RequestResult> warmupResults = run(warmup, counted);
    failIfUnexpected(name + " warmup", warmupResults);
    List<RequestResult> measured = run(samples, counted);
    failIfUnexpected(name, measured);
    WorkloadStats stats = new WorkloadStats(measured, 0);
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("scenario", name);
    report.put("warmupCount", warmup);
    report.put("measuredSamples", samples);
    report.put("successfulSampleCount", stats.successful());
    report.put("actualInvocations", invocations.get());
    report.putAll(WorkloadStats.latencyReport(stats.successfulLatency()));
    report.put("percentileMethod", LatencyStats.PERCENTILE_METHOD);
    if (invocations.get() != warmup + samples) {
      throw new IllegalStateException(
          name
              + " invocation count mismatch: expected "
              + (warmup + samples)
              + " but observed "
              + invocations.get());
    }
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
