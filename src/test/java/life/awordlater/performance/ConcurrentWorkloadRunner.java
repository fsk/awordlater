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
  private final NanoClock clock;

  ConcurrentWorkloadRunner(DataSource dataSource, JdbcTemplate jdbc) {
    this(
        dataSource,
        jdbc,
        Long.getLong("performance.hikari.sampleMs", 25L),
        Long.getLong("performance.taskTimeoutMs", 30_000L),
        Long.getLong("performance.workloadTimeoutMs", 120_000L),
        true,
        NanoClock.system());
  }

  ConcurrentWorkloadRunner(long taskTimeoutMs, long workloadTimeoutMs) {
    this(null, null, 25L, taskTimeoutMs, workloadTimeoutMs, false, NanoClock.system());
  }

  ConcurrentWorkloadRunner(long taskTimeoutMs, long workloadTimeoutMs, NanoClock clock) {
    this(null, null, 25L, taskTimeoutMs, workloadTimeoutMs, false, clock);
  }

  private ConcurrentWorkloadRunner(
      DataSource dataSource,
      JdbcTemplate jdbc,
      long samplingIntervalMs,
      long taskTimeoutMs,
      long workloadTimeoutMs,
      boolean monitoringEnabled,
      NanoClock clock) {
    this.dataSource = dataSource;
    this.jdbc = jdbc;
    this.samplingIntervalMs = samplingIntervalMs;
    this.taskTimeoutMs = taskTimeoutMs;
    this.workloadTimeoutMs = workloadTimeoutMs;
    this.monitoringEnabled = monitoringEnabled;
    this.clock = clock;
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
    long started = clock.nanoTime();
    long workloadDeadline = started + TimeUnit.MILLISECONDS.toNanos(workloadTimeoutMs);
    try {
      for (Callable<Void> task : tasks) {
        SubmittedTask submittedTask = new SubmittedTask();
        submittedTask.submittedNanos.set(clock.nanoTime());
        submittedTask.future =
            pool.submit(
                () -> {
                  submittedTask.startedNanos.set(clock.nanoTime());
                  RequestResult result = execute(task, clock);
                  submittedTask.completedNanos.set(clock.nanoTime());
                  return result;
                });
        submitted.add(submittedTask);
      }
      List<RequestResult> results = new ArrayList<>();
      for (SubmittedTask submittedTask : submitted) {
        results.add(collect(submittedTask, workloadDeadline));
      }
      return new WorkloadRun(
          new WorkloadStats(results, clock.nanoTime() - started),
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
    return execute(task, NanoClock.system());
  }

  static RequestResult execute(Callable<?> task, NanoClock clock) {
    long started = clock.nanoTime();
    try {
      task.call();
      return RequestResult.success(clock.nanoTime() - started);
    } catch (BusinessException exception) {
      long elapsed = clock.nanoTime() - started;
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
      return RequestResult.timeout(clock.nanoTime() - started, "interrupted");
    } catch (Exception exception) {
      return RequestResult.unexpected(clock.nanoTime() - started, summary(exception));
    }
  }

  private RequestResult collect(SubmittedTask submittedTask, long workloadDeadline)
      throws InterruptedException {
    Future<RequestResult> future = submittedTask.future;
    if (future.isDone()) {
      return classifyCompleted(submittedTask, workloadDeadline);
    }
    long now = clock.nanoTime();
    if (now >= workloadDeadline) {
      return timeoutIfUnfinished(submittedTask, workloadDeadline, "workload timeout");
    }
    while (submittedTask.startedNanos.get() == 0L && !future.isDone()) {
      now = clock.nanoTime();
      long queueRemaining = workloadDeadline - now;
      if (queueRemaining <= 0L) {
        return timeoutIfUnfinished(submittedTask, workloadDeadline, "workload timeout");
      }
      try {
        future.get(
            Math.min(queueRemaining, TimeUnit.MILLISECONDS.toNanos(5)), TimeUnit.NANOSECONDS);
        return classifyCompleted(submittedTask, workloadDeadline);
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
      return classifyCompleted(submittedTask, workloadDeadline);
    }
    now = clock.nanoTime();
    long started = submittedTask.startedNanos.get();
    long deadline =
        Math.min(workloadDeadline, started + TimeUnit.MILLISECONDS.toNanos(taskTimeoutMs));
    long remaining = deadline - now;
    if (remaining <= 0L) {
      return timeoutIfUnfinished(
          submittedTask,
          workloadDeadline,
          now >= workloadDeadline ? "workload timeout" : "task timeout");
    }
    try {
      future.get(remaining, TimeUnit.NANOSECONDS);
      return classifyCompleted(submittedTask, workloadDeadline);
    } catch (TimeoutException exception) {
      if (future.isDone()) {
        return classifyCompleted(submittedTask, workloadDeadline);
      }
      future.cancel(true);
      String reason =
          clock.nanoTime() >= workloadDeadline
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

  private RequestResult classifyCompleted(SubmittedTask submittedTask, long workloadDeadline)
      throws InterruptedException {
    submittedTask.collectedNanos.set(clock.nanoTime());
    RequestResult result = completed(submittedTask.future);
    long started = submittedTask.startedNanos.get();
    long completedAt = submittedTask.completedNanos.get();
    if (started == 0L || completedAt == 0L) {
      return result;
    }
    if (!completedOnTime(started, completedAt, taskTimeoutMs, workloadDeadline)) {
      String reason = completedAt > workloadDeadline ? "workload timeout" : "task timeout";
      return RequestResult.timeout(result.elapsedNanos(), reason);
    }
    return result;
  }

  static boolean completedOnTime(
      long startedNanos, long completedNanos, long taskTimeoutMs, long workloadDeadline) {
    long executionDeadline = startedNanos + TimeUnit.MILLISECONDS.toNanos(taskTimeoutMs);
    long deadline = Math.min(workloadDeadline, executionDeadline);
    return completedNanos <= deadline;
  }

  private RequestResult timeoutIfUnfinished(
      SubmittedTask submittedTask, long workloadDeadline, String reason)
      throws InterruptedException {
    if (submittedTask.future.isDone()) {
      return classifyCompleted(submittedTask, workloadDeadline);
    }
    submittedTask.future.cancel(true);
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

  static final class SubmittedTask {
    private final AtomicLong submittedNanos = new AtomicLong();
    private final AtomicLong startedNanos = new AtomicLong();
    private final AtomicLong completedNanos = new AtomicLong();
    private final AtomicLong collectedNanos = new AtomicLong();
    private Future<RequestResult> future;
  }

  record WorkloadRun(
      WorkloadStats stats,
      java.util.Map<String, Object> hikari,
      java.util.Map<String, Object> locks) {}
}
