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
import java.util.concurrent.atomic.AtomicLong;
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
  private final boolean monitoringEnabled;

  ConcurrentWorkloadRunner(DataSource dataSource, JdbcTemplate jdbc) {
    this(
        dataSource,
        jdbc,
        Long.getLong("performance.hikari.sampleMs", 25L),
        Long.getLong("performance.taskTimeoutMs", 30_000L),
        Long.getLong("performance.workloadTimeoutMs", 120_000L),
        true);
  }

  ConcurrentWorkloadRunner(long taskTimeoutMs, long workloadTimeoutMs) {
    this(null, null, 25L, taskTimeoutMs, workloadTimeoutMs, false);
  }

  private ConcurrentWorkloadRunner(
      DataSource dataSource,
      JdbcTemplate jdbc,
      long samplingIntervalMs,
      long taskTimeoutMs,
      long workloadTimeoutMs,
      boolean monitoringEnabled) {
    this.dataSource = dataSource;
    this.jdbc = jdbc;
    this.samplingIntervalMs = samplingIntervalMs;
    this.taskTimeoutMs = taskTimeoutMs;
    this.workloadTimeoutMs = workloadTimeoutMs;
    this.monitoringEnabled = monitoringEnabled;
  }

  WorkloadRun run(int workers, List<Callable<Void>> tasks) throws InterruptedException {
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    HikariSampler hikari =
        monitoringEnabled ? new HikariSampler(dataSource, samplingIntervalMs) : null;
    PostgresLockSampler locks =
        monitoringEnabled ? new PostgresLockSampler(jdbc, samplingIntervalMs) : null;
    List<SubmittedTask> submitted = new ArrayList<>();
    if (hikari != null) {
      hikari.start();
    }
    if (locks != null) {
      locks.start();
    }
    long started = System.nanoTime();
    long workloadDeadline = started + TimeUnit.MILLISECONDS.toNanos(workloadTimeoutMs);
    try {
      for (Callable<Void> task : tasks) {
        SubmittedTask submittedTask = new SubmittedTask();
        submittedTask.future =
            pool.submit(
                () -> {
                  submittedTask.startedNanos.set(System.nanoTime());
                  return execute(task);
                });
        submitted.add(submittedTask);
      }
      List<RequestResult> results = new ArrayList<>();
      for (SubmittedTask submittedTask : submitted) {
        results.add(collect(submittedTask, workloadDeadline));
      }
      return new WorkloadRun(
          new WorkloadStats(results, System.nanoTime() - started),
          hikari == null ? java.util.Map.of("available", false) : hikari.report(),
          locks == null ? java.util.Map.of("available", false) : locks.report());
    } finally {
      for (SubmittedTask submittedTask : submitted) {
        if (submittedTask.future != null && !submittedTask.future.isDone()) {
          submittedTask.future.cancel(true);
        }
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
        if (hikari != null) {
          hikari.close();
        }
        if (locks != null) {
          locks.close();
        }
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
      if (isExpectedConflict(exception.errorCode())) {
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

  private RequestResult collect(SubmittedTask submittedTask, long workloadDeadline)
      throws InterruptedException {
    Future<RequestResult> future = submittedTask.future;
    if (future.isDone()) {
      return completed(future);
    }
    long now = System.nanoTime();
    if (now >= workloadDeadline) {
      return timeoutIfUnfinished(future, "workload timeout");
    }
    while (submittedTask.startedNanos.get() == 0L && !future.isDone()) {
      now = System.nanoTime();
      long queueRemaining = workloadDeadline - now;
      if (queueRemaining <= 0L) {
        return timeoutIfUnfinished(future, "workload timeout");
      }
      try {
        return future.get(
            Math.min(queueRemaining, TimeUnit.MILLISECONDS.toNanos(5)), TimeUnit.NANOSECONDS);
      } catch (TimeoutException ignored) {
        // Keep waiting until the worker starts or the workload deadline expires.
      } catch (InterruptedException exception) {
        future.cancel(true);
        Thread.currentThread().interrupt();
        throw exception;
      } catch (ExecutionException exception) {
        Throwable cause = exception.getCause() == null ? exception : exception.getCause();
        return RequestResult.unexpected(null, summary(cause));
      }
    }
    if (future.isDone()) {
      return completed(future);
    }
    now = System.nanoTime();
    long started = submittedTask.startedNanos.get();
    long deadline =
        Math.min(workloadDeadline, started + TimeUnit.MILLISECONDS.toNanos(taskTimeoutMs));
    long remaining = deadline - now;
    if (remaining <= 0L) {
      return timeoutIfUnfinished(
          future, now >= workloadDeadline ? "workload timeout" : "task timeout");
    }
    try {
      return future.get(remaining, TimeUnit.NANOSECONDS);
    } catch (TimeoutException exception) {
      if (future.isDone()) {
        return completed(future);
      }
      future.cancel(true);
      String reason =
          System.nanoTime() >= workloadDeadline
              ? "workload timeout"
              : submittedTask.startedNanos.get() == 0L ? "workload timeout" : "task timeout";
      return RequestResult.timeout(null, reason);
    } catch (InterruptedException exception) {
      future.cancel(true);
      Thread.currentThread().interrupt();
      throw exception;
    } catch (ExecutionException exception) {
      Throwable cause = exception.getCause() == null ? exception : exception.getCause();
      return RequestResult.unexpected(null, summary(cause));
    }
  }

  private static RequestResult timeoutIfUnfinished(Future<RequestResult> future, String reason)
      throws InterruptedException {
    if (future.isDone()) {
      return completed(future);
    }
    future.cancel(true);
    return RequestResult.timeout(null, reason);
  }

  private static RequestResult completed(Future<RequestResult> future) throws InterruptedException {
    try {
      return future.get();
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw exception;
    } catch (ExecutionException exception) {
      Throwable cause = exception.getCause() == null ? exception : exception.getCause();
      return RequestResult.unexpected(null, summary(cause));
    }
  }

  private static boolean isExpectedConflict(ErrorCode errorCode) {
    return errorCode == ErrorCode.CONFLICT
        || errorCode == ErrorCode.PLAN_IDEMPOTENCY_CONFLICT
        || errorCode == ErrorCode.EMAIL_ALREADY_EXISTS
        || errorCode == ErrorCode.EMPTY_DICTIONARY
        || errorCode == ErrorCode.OPTIMISTIC_LOCK_CONFLICT;
  }

  private static String summary(Throwable throwable) {
    String message = throwable.getMessage();
    return throwable.getClass().getSimpleName() + (message == null ? "" : ": " + message);
  }

  private static final class SubmittedTask {
    private final AtomicLong startedNanos = new AtomicLong();
    private Future<RequestResult> future;
  }

  record WorkloadRun(
      WorkloadStats stats,
      java.util.Map<String, Object> hikari,
      java.util.Map<String, Object> locks) {}
}
