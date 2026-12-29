package life.awordlater.performance;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.jdbc.core.JdbcTemplate;

final class PostgresLockSampler implements AutoCloseable {

  private final JdbcTemplate jdbc;
  private final long intervalMs;
  private final List<Sample> samples = new ArrayList<>();
  private final AtomicBoolean running = new AtomicBoolean();
  private Thread thread;

  PostgresLockSampler(JdbcTemplate jdbc, long intervalMs) {
    this.jdbc = jdbc;
    this.intervalMs = intervalMs;
  }

  void start() {
    if (jdbc == null || !running.compareAndSet(false, true)) {
      return;
    }
    thread = new Thread(this::loop, "postgres-lock-sampler");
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
    sampleOnce();
  }

  Map<String, Object> report() {
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("samplingIntervalMs", intervalMs);
    report.put("sampleCount", samples.size());
    int maxWaiting = 0;
    int maxUngranted = 0;
    int waitingSamples = 0;
    for (Sample sample : samples) {
      maxWaiting = Math.max(maxWaiting, sample.waitingSessions);
      maxUngranted = Math.max(maxUngranted, sample.ungrantedLocks);
      if (sample.waitingSessions > 0 || sample.ungrantedLocks > 0) {
        waitingSamples++;
      }
    }
    report.put("maxWaitingSessions", samples.isEmpty() ? null : maxWaiting);
    report.put("maxUngrantedLocks", samples.isEmpty() ? null : maxUngranted);
    report.put(
        "waitingSamplePercentage",
        samples.isEmpty() ? null : waitingSamples * 100.0 / samples.size());
    report.put(
        "interpretation",
        "PostgreSQL lock waits are sampled independently from Hikari pending threads.");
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
    if (jdbc == null) {
      return;
    }
    Integer waiting =
        jdbc.queryForObject(
            """
            select count(*)
            from pg_stat_activity
            where datname = current_database()
              and wait_event_type = 'Lock'
              and pid <> pg_backend_pid()
            """,
            Integer.class);
    Integer ungranted =
        jdbc.queryForObject("select count(*) from pg_locks where not granted", Integer.class);
    samples.add(new Sample(waiting == null ? 0 : waiting, ungranted == null ? 0 : ungranted));
  }

  private record Sample(int waitingSessions, int ungrantedLocks) {}
}
