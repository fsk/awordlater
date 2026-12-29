package life.awordlater.performance;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import org.springframework.jdbc.core.JdbcTemplate;

final class ConcurrentWorkloadRunner {

  private final DataSource dataSource;
  private final JdbcTemplate jdbc;
  private final long samplingIntervalMs;
  private final long taskTimeoutMs;
  private final long workloadTimeoutMs;

  ConcurrentWorkloadRunner(DataSource dataSource, JdbcTemplate jdbc) {
    this.dataSource = dataSource;
    this.jdbc = jdbc;
    this.samplingIntervalMs = Long.getLong("performance.hikari.sampleMs", 25L);
    this.taskTimeoutMs = Long.getLong("performance.taskTimeoutMs", 30_000L);
    this.workloadTimeoutMs = Long.getLong("performance.workloadTimeoutMs", 120_000L);
  }

  WorkloadRun run(int workers, List<Callable<Void>> tasks) throws InterruptedException {
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    HikariSampler hikari = new HikariSampler(dataSource, samplingIntervalMs);
    PostgresLockSampler locks = new PostgresLockSampler(jdbc, samplingIntervalMs);
    List<Future<RequestResult>> futures = new ArrayList<>();
    hikari.start();
    locks.start();
    long started = System.nanoTime();
    try {
      for (Callable<Void> task : tasks) {
        futures.add(pool.submit(() -> execute(task)));
      }
      List<RequestResult> results = new ArrayList<>();
      long deadline = started + TimeUnit.MILLISECONDS.toNanos(workloadTimeoutMs);
      for (Future<RequestResult> future : futures) {
        results.add(await(future, deadline));
      }
      return new WorkloadRun(
          new WorkloadStats(results, System.nanoTime() - started), hikari.report(), locks.report());
    } finally {
      for (Future<RequestResult> future : futures) {
        future.cancel(true);
      }
      pool.shutdownNow();
      try {
        if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
          pool.shutdownNow();
        }
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
        throw exception;
      } finally {
        hikari.close();
        locks.close();
      }
    }
  }

  static RequestResult execute(Callable<?> task) {
    long started = System.nanoTime();
    try {
      task.call();
      return RequestResult.success(System.nanoTime() - started);
    } catch (BusinessException exception) {
      long elapsed = System.nanoTime() - started;
      if (exception.errorCode() == ErrorCode.DAILY_LIMIT_EXCEEDED) {
        return RequestResult.rejection(
            WorkloadOutcome.EXPECTED_QUOTA_REJECTION, elapsed, exception.errorCode().name());
      }
      if (exception.errorCode() == ErrorCode.CONFLICT) {
        return RequestResult.rejection(
            WorkloadOutcome.EXPECTED_CONFLICT, elapsed, exception.errorCode().name());
      }
      return RequestResult.unexpected(elapsed, summary(exception));
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      return RequestResult.timeout(System.nanoTime() - started, "interrupted");
    } catch (Exception exception) {
      return RequestResult.unexpected(System.nanoTime() - started, summary(exception));
    }
  }

  private RequestResult await(Future<RequestResult> future, long deadlineNanos)
      throws InterruptedException {
    long remaining = deadlineNanos - System.nanoTime();
    if (remaining <= 0) {
      future.cancel(true);
      return RequestResult.timeout(null, "workload timeout");
    }
    try {
      long waitMs = Math.min(taskTimeoutMs, TimeUnit.NANOSECONDS.toMillis(remaining) + 1);
      return future.get(waitMs, TimeUnit.MILLISECONDS);
    } catch (TimeoutException exception) {
      future.cancel(true);
      return RequestResult.timeout(null, "task timeout");
    } catch (InterruptedException exception) {
      future.cancel(true);
      Thread.currentThread().interrupt();
      throw exception;
    } catch (ExecutionException exception) {
      Throwable cause = exception.getCause() == null ? exception : exception.getCause();
      return RequestResult.unexpected(null, summary(cause));
    }
  }

  private static String summary(Throwable throwable) {
    String message = throwable.getMessage();
    return throwable.getClass().getSimpleName() + (message == null ? "" : ": " + message);
  }

  record WorkloadRun(
      WorkloadStats stats,
      java.util.Map<String, Object> hikari,
      java.util.Map<String, Object> locks) {}
}
