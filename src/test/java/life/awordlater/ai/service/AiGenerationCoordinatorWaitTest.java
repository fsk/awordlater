package life.awordlater.ai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import life.awordlater.ai.configuration.AiProperties;
import life.awordlater.ai.configuration.MonotonicClock;
import life.awordlater.ai.metrics.AiMetrics;
import life.awordlater.ai.model.ApprovedDictionaryContent;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.repository.GenerationCoordinatorRepository;
import life.awordlater.shared.exception.BusinessException;
import org.junit.jupiter.api.Test;

class AiGenerationCoordinatorWaitTest {

  @Test
  void waitUsesMonotonicDeadlineEvenIfBusinessClockMoves() {
    AtomicLong nanos = new AtomicLong(0);
    MonotonicClock monotonic = nanos::get;
    SharedDictionaryService dictionary = mock(SharedDictionaryService.class);
    GenerationCoordinatorRepository generations = mock(GenerationCoordinatorRepository.class);
    when(dictionary.lookup(any()))
        .thenAnswer(
            invocation -> {
              nanos.addAndGet(Duration.ofMillis(5).toNanos());
              return Optional.empty();
            });
    when(generations.find(any()))
        .thenReturn(
            Optional.of(
                new GenerationCoordinatorRepository.GenerationLease(
                    java.util.UUID.randomUUID(),
                    1L,
                    "OWNED",
                    Instant.parse("2026-01-01T00:00:00Z"))));
    AiGenerationCoordinator coordinator =
        new AiGenerationCoordinator(
            generations,
            dictionary,
            properties(),
            new AiMetrics(new SimpleMeterRegistry()),
            Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC),
            monotonic);
    Optional<ApprovedDictionaryContent> result =
        coordinator.awaitExisting(new DictionaryKey("abandon", "en", "tr"));
    assertThat(result).isEmpty();
    assertThat(nanos.get()).isGreaterThanOrEqualTo(Duration.ofMillis(20).toNanos());
  }

  @Test
  void successfulLookupBeforeDeadlineReturnsContent() {
    SharedDictionaryService dictionary = mock(SharedDictionaryService.class);
    GenerationCoordinatorRepository generations = mock(GenerationCoordinatorRepository.class);
    ApprovedDictionaryContent content = mock(ApprovedDictionaryContent.class);
    when(dictionary.lookup(any())).thenReturn(Optional.of(content));
    AiGenerationCoordinator coordinator =
        new AiGenerationCoordinator(
            generations,
            dictionary,
            properties(),
            new AiMetrics(new SimpleMeterRegistry()),
            Clock.offset(
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC),
                Duration.ofDays(3)),
            () -> 0L);
    Optional<ApprovedDictionaryContent> result =
        coordinator.awaitExisting(new DictionaryKey("abandon", "en", "tr"));
    assertThat(result).contains(content);
  }

  @Test
  void businessClockMovingBackwardsDoesNotExtendTheMonotonicDeadline() {
    AtomicLong nanos = new AtomicLong(0);
    SharedDictionaryService dictionary = mock(SharedDictionaryService.class);
    GenerationCoordinatorRepository generations = mock(GenerationCoordinatorRepository.class);
    when(dictionary.lookup(any()))
        .thenAnswer(
            invocation -> {
              nanos.addAndGet(Duration.ofMillis(5).toNanos());
              return Optional.empty();
            });
    when(generations.find(any()))
        .thenReturn(
            Optional.of(
                new GenerationCoordinatorRepository.GenerationLease(
                    java.util.UUID.randomUUID(),
                    1L,
                    "OWNED",
                    Instant.parse("2026-01-01T00:00:00Z"))));
    AiGenerationCoordinator coordinator =
        new AiGenerationCoordinator(
            generations,
            dictionary,
            properties(),
            new AiMetrics(new SimpleMeterRegistry()),
            Clock.offset(
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC),
                Duration.ofDays(-2)),
            nanos::get);
    assertThat(coordinator.awaitExisting(new DictionaryKey("abandon", "en", "tr"))).isEmpty();
    assertThat(nanos.get()).isGreaterThanOrEqualTo(Duration.ofMillis(20).toNanos());
  }

  @Test
  void interruptedWaiterStops() {
    SharedDictionaryService dictionary = mock(SharedDictionaryService.class);
    GenerationCoordinatorRepository generations = mock(GenerationCoordinatorRepository.class);
    when(dictionary.lookup(any())).thenReturn(Optional.empty());
    when(generations.find(any()))
        .thenReturn(
            Optional.of(
                new GenerationCoordinatorRepository.GenerationLease(
                    java.util.UUID.randomUUID(),
                    1L,
                    "OWNED",
                    Instant.parse("2026-01-01T00:00:00Z"))));
    AiGenerationCoordinator coordinator =
        new AiGenerationCoordinator(
            generations,
            dictionary,
            properties(),
            new AiMetrics(new SimpleMeterRegistry()),
            Clock.systemUTC(),
            () -> 0L);
    Thread.currentThread().interrupt();
    assertThatThrownBy(() -> coordinator.awaitExisting(new DictionaryKey("abandon", "en", "tr")))
        .isInstanceOf(BusinessException.class);
    Thread.interrupted();
  }

  private static AiProperties properties() {
    return new AiProperties(
        true,
        "mock",
        "mock",
        Duration.ofSeconds(1),
        1,
        100,
        Duration.ofMinutes(5),
        Duration.ofSeconds(6),
        Duration.ofSeconds(8),
        Duration.ofMillis(20),
        Duration.ofMillis(1),
        3,
        2,
        2);
  }
}
