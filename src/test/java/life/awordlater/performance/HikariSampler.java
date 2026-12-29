package life.awordlater.performance;

import com.zaxxer.hikari.HikariConfigMXBean;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import life.awordlater.usage.SqlStatementCapture;

final class HikariSampler implements AutoCloseable {

  private final HikariPoolMXBean pool;
  private final HikariConfigMXBean config;
  private final long intervalMs;
  private final List<Sample> samples = new ArrayList<>();
  private final AtomicBoolean running = new AtomicBoolean();
  private Thread thread;
  private long startedNanos;
  private long stoppedNanos;

  HikariSampler(DataSource dataSource, long intervalMs) {
    this.intervalMs = intervalMs;
    HikariDataSource hikari = unwrap(dataSource);
    this.pool = hikari == null ? null : hikari.getHikariPoolMXBean();
    this.config = hikari == null ? null : hikari.getHikariConfigMXBean();
  }

  void start() {
    if (pool == null || !running.compareAndSet(false, true)) {
      return;
    }
    startedNanos = System.nanoTime();
    thread = new Thread(this::loop, "hikari-benchmark-sampler");
    thread.setDaemon(true);
    thread.start();
  }

  @Override
  public void close() {
    running.set(false);
    if (thread != null) {
      thread.interrupt();
      try {
        thread.join(2_000);
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
      }
    }
    stoppedNanos = System.nanoTime();
    sampleOnce();
  }

  Map<String, Object> report() {
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("available", pool != null);
    report.put("samplingIntervalMs", intervalMs);
    report.put("sampleCount", samples.size());
    report.put(
        "samplingDurationMs",
        startedNanos == 0
            ? 0
            : (Math.max(stoppedNanos, startedNanos) - startedNanos) / 1_000_000.0);
    report.put("configuredMaximumPoolSize", config == null ? null : config.getMaximumPoolSize());
    if (samples.isEmpty()) {
      report.put("maxActiveConnections", null);
      report.put("averageActiveConnections", null);
      report.put("maxPendingThreads", null);
      report.put("averagePendingThreads", null);
      report.put("pendingSamplePercentage", null);
      report.put("approximatePressureMs", null);
      return report;
    }
    int maxActive = 0;
    int maxPending = 0;
    long activeSum = 0;
    long pendingSum = 0;
    int pendingSamples = 0;
    for (Sample sample : samples) {
      maxActive = Math.max(maxActive, sample.active);
      maxPending = Math.max(maxPending, sample.pending);
      activeSum += sample.active;
      pendingSum += sample.pending;
      if (sample.pending > 0) {
        pendingSamples++;
      }
    }
    report.put("maxActiveConnections", maxActive);
    report.put("averageActiveConnections", activeSum / (double) samples.size());
    report.put("maxPendingThreads", maxPending);
    report.put("averagePendingThreads", pendingSum / (double) samples.size());
    report.put("pendingSamplePercentage", pendingSamples * 100.0 / samples.size());
    report.put("approximatePressureMs", pendingSamples * intervalMs);
    report.put(
        "zeroPendingDoesNotProveNoWait",
        "A zero pending sample does not prove that no connection wait occurred between samples.");
    List<Map<String, Object>> timeline = new ArrayList<>();
    for (Sample sample : samples) {
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("timestampNanos", sample.timestampNanos);
      row.put("active", sample.active);
      row.put("idle", sample.idle);
      row.put("total", sample.total);
      row.put("pending", sample.pending);
      timeline.add(row);
    }
    report.put("samples", timeline);
    return report;
  }

  private void loop() {
    while (running.get()) {
      sampleOnce();
      try {
        Thread.sleep(intervalMs);
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
        return;
      }
    }
  }

  private synchronized void sampleOnce() {
    if (pool == null) {
      return;
    }
    samples.add(
        new Sample(
            System.nanoTime(),
            pool.getActiveConnections(),
            pool.getIdleConnections(),
            pool.getTotalConnections(),
            pool.getThreadsAwaitingConnection()));
  }

  static HikariDataSource unwrap(DataSource dataSource) {
    DataSource current = dataSource;
    if (current instanceof SqlStatementCapture capture) {
      current = capture.getTargetDataSource();
    }
    if (current instanceof HikariDataSource hikari) {
      return hikari;
    }
    return null;
  }

  private record Sample(long timestampNanos, int active, int idle, int total, int pending) {}
}
