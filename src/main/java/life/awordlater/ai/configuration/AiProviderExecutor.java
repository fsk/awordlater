package life.awordlater.ai.configuration;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import life.awordlater.ai.metrics.AiMetrics;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import org.springframework.stereotype.Component;

@Component
public class AiProviderExecutor {

  private final ThreadPoolExecutor executor;
  private final Duration timeout;
  private final AiMetrics metrics;

  public AiProviderExecutor(AiProperties properties, AiMetrics metrics) {
    this.timeout = properties.providerTimeout();
    this.metrics = metrics;
    this.executor =
        new ThreadPoolExecutor(
            properties.providerMaxConcurrency(),
            properties.providerMaxConcurrency(),
            0L,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(Math.max(1, properties.providerQueueCapacity())),
            namedThreads(),
            new ThreadPoolExecutor.AbortPolicy());
    this.executor.allowCoreThreadTimeOut(false);
  }

  public <T> T call(Callable<T> work) {
    Future<T> future;
    try {
      future = executor.submit(work);
    } catch (RejectedExecutionException exception) {
      metrics.providerOverload();
      throw new BusinessException(ErrorCode.AI_PROVIDER_OVERLOADED);
    }
    long started = System.nanoTime();
    try {
      T result = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
      metrics.recordProviderDuration(System.nanoTime() - started);
      return result;
    } catch (TimeoutException exception) {
      future.cancel(true);
      metrics.providerTimeout();
      metrics.recordProviderDuration(System.nanoTime() - started);
      throw new BusinessException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
    } catch (InterruptedException exception) {
      future.cancel(true);
      Thread.currentThread().interrupt();
      throw new BusinessException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
    } catch (ExecutionException exception) {
      metrics.recordProviderDuration(System.nanoTime() - started);
      Throwable cause = exception.getCause();
      if (cause instanceof BusinessException business) {
        throw business;
      }
      if (cause instanceof RuntimeException runtime) {
        throw runtime;
      }
      throw new BusinessException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
    }
  }

  public int activeCount() {
    return executor.getActiveCount();
  }

  public int poolSize() {
    return executor.getPoolSize();
  }

  public int queueSize() {
    return executor.getQueue().size();
  }

  @PreDestroy
  public void shutdown() {
    executor.shutdownNow();
    try {
      executor.awaitTermination(2, TimeUnit.SECONDS);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }

  private static ThreadFactory namedThreads() {
    AtomicInteger sequence = new AtomicInteger();
    return runnable -> {
      Thread thread = new Thread(runnable);
      thread.setName("ai-provider-" + sequence.incrementAndGet());
      thread.setDaemon(true);
      return thread;
    };
  }
}
