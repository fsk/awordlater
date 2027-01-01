package life.awordlater.ai.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import life.awordlater.ai.metrics.AiMetrics;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AiProviderExecutorTest {

  private AiProviderExecutor executor;

  @AfterEach
  void stop() {
    if (executor != null) {
      executor.shutdown();
    }
  }

  @Test
  void timeoutCancelsWaitAndDoesNotUseUnboundedThreads() {
    executor = executor(1, 1, Duration.ofMillis(80));
    assertThatThrownBy(
            () ->
                executor.call(
                    () -> {
                      Thread.sleep(2_000);
                      return "late";
                    }))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.AI_PROVIDER_UNAVAILABLE);
    assertThat(executor.poolSize()).isLessThanOrEqualTo(1);
  }

  @Test
  void saturatedQueueRejectsAdditionalWork() throws Exception {
    executor = executor(1, 1, Duration.ofSeconds(2));
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    Thread first =
        Thread.ofVirtual()
            .start(
                () ->
                    executor.call(
                        () -> {
                          started.countDown();
                          release.await(2, TimeUnit.SECONDS);
                          return "one";
                        }));
    assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
    Thread second =
        Thread.ofVirtual()
            .start(
                () ->
                    executor.call(
                        () -> {
                          release.await(2, TimeUnit.SECONDS);
                          return "two";
                        }));
    Thread.sleep(50);
    assertThatThrownBy(() -> executor.call(() -> "three"))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.AI_PROVIDER_OVERLOADED);
    release.countDown();
    first.join(2_000);
    second.join(2_000);
  }

  @Test
  void interruptedCallerStopsWaiting() throws Exception {
    executor = executor(1, 1, Duration.ofSeconds(2));
    CountDownLatch started = new CountDownLatch(1);
    AtomicInteger failures = new AtomicInteger();
    Thread caller =
        Thread.ofVirtual()
            .start(
                () -> {
                  try {
                    executor.call(
                        () -> {
                          started.countDown();
                          Thread.sleep(2_000);
                          return "late";
                        });
                  } catch (BusinessException exception) {
                    failures.incrementAndGet();
                  }
                });
    assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
    caller.interrupt();
    caller.join(2_000);
    assertThat(failures.get()).isEqualTo(1);
  }

  @Test
  void successfulCallReturnsProviderResult() {
    executor = executor(2, 2, Duration.ofSeconds(1));
    List<String> results = new ArrayList<>();
    results.add(executor.call(() -> "ok"));
    assertThat(results).containsExactly("ok");
  }

  private static AiProviderExecutor executor(int concurrency, int queue, Duration timeout) {
    AiProperties properties =
        new AiProperties(
            true,
            "mock",
            "mock",
            timeout,
            1,
            100,
            Duration.ofMinutes(30),
            Duration.ofSeconds(40),
            Duration.ofSeconds(45),
            Duration.ofSeconds(8),
            Duration.ofMillis(40),
            20,
            concurrency,
            queue);
    return new AiProviderExecutor(properties, new AiMetrics(new SimpleMeterRegistry()));
  }
}
