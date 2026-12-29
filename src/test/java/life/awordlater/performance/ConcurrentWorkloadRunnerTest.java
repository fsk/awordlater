package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ConcurrentWorkloadRunnerTest {

  @Test
  void successfulTasksAreCollected() throws Exception {
    ConcurrentWorkloadRunner runner = new ConcurrentWorkloadRunner(1_000L, 5_000L);
    ConcurrentWorkloadRunner.WorkloadRun run =
        runner.run(2, List.of(success(), success(), success()));

    assertThat(run.stats().successful()).isEqualTo(3);
    assertThat(run.stats().timeouts()).isZero();
    assertThat(workerThreads()).isZero();
  }

  @Test
  void outOfOrderCompletionKeepsSuccessfulResults() throws Exception {
    ConcurrentWorkloadRunner runner = new ConcurrentWorkloadRunner(2_000L, 5_000L);
    CountDownLatch slowStarted = new CountDownLatch(1);
    List<Callable<Void>> tasks = new ArrayList<>();
    tasks.add(
        () -> {
          slowStarted.countDown();
          Thread.sleep(200);
          return null;
        });
    tasks.add(
        () -> {
          assertThat(slowStarted.await(1, TimeUnit.SECONDS)).isTrue();
          return null;
        });

    ConcurrentWorkloadRunner.WorkloadRun run = runner.run(2, tasks);

    assertThat(run.stats().successful()).isEqualTo(2);
    assertThat(run.stats().timeouts()).isZero();
  }

  @Test
  void individualTimeoutCancelsOnlyTheOverdueTask() throws Exception {
    ConcurrentWorkloadRunner runner = new ConcurrentWorkloadRunner(150L, 5_000L);
    ConcurrentWorkloadRunner.WorkloadRun run =
        runner.run(
            2,
            List.of(
                success(),
                () -> {
                  Thread.sleep(2_000);
                  return null;
                }));

    assertThat(run.stats().successful()).isEqualTo(1);
    assertThat(run.stats().timeouts()).isEqualTo(1);
  }

  @Test
  void overallTimeoutDoesNotReclassifyCompletedSuccess() throws Exception {
    ConcurrentWorkloadRunner runner = new ConcurrentWorkloadRunner(5_000L, 200L);
    ConcurrentWorkloadRunner.WorkloadRun run =
        runner.run(
            2,
            List.of(
                success(),
                () -> {
                  Thread.sleep(2_000);
                  return null;
                }));

    assertThat(run.stats().successful()).isEqualTo(1);
    assertThat(run.stats().timeouts()).isEqualTo(1);
  }

  @Test
  void cancelledUnfinishedTasksDoNotLeakWorkers() throws Exception {
    ConcurrentWorkloadRunner runner = new ConcurrentWorkloadRunner(100L, 1_000L);
    AtomicInteger started = new AtomicInteger();
    ConcurrentWorkloadRunner.WorkloadRun run =
        runner.run(
            1,
            List.of(
                () -> {
                  started.incrementAndGet();
                  Thread.sleep(5_000);
                  return null;
                }));

    assertThat(started.get()).isEqualTo(1);
    assertThat(run.stats().timeouts()).isEqualTo(1);
    assertThat(workerThreads()).isZero();
  }

  @Test
  void interruptedWorkerPreservesTimeoutClassification() throws Exception {
    ConcurrentWorkloadRunner runner = new ConcurrentWorkloadRunner(5_000L, 5_000L);
    ConcurrentWorkloadRunner.WorkloadRun run =
        runner.run(
            1,
            List.of(
                () -> {
                  Thread.currentThread().interrupt();
                  throw new InterruptedException("stopped");
                }));

    assertThat(run.stats().timeouts()).isEqualTo(1);
    assertThat(run.stats().successful()).isZero();
  }

  @Test
  void interruptedCallerRestoresInterruptFlag() {
    ConcurrentWorkloadRunner runner = new ConcurrentWorkloadRunner(5_000L, 5_000L);
    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(() -> runner.run(1, List.of(success())))
          .isInstanceOf(InterruptedException.class);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  private static Callable<Void> success() {
    return () -> null;
  }

  private static long workerThreads() {
    return Thread.getAllStackTraces().keySet().stream()
        .filter(thread -> thread.getName().startsWith("pool-") && thread.isAlive())
        .count();
  }
}
