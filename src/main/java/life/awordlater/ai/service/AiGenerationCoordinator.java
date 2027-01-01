package life.awordlater.ai.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import life.awordlater.ai.configuration.AiProperties;
import life.awordlater.ai.configuration.MonotonicClock;
import life.awordlater.ai.metrics.AiMetrics;
import life.awordlater.ai.model.ApprovedDictionaryContent;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.repository.GenerationCoordinatorRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AiGenerationCoordinator {

  private final GenerationCoordinatorRepository generations;
  private final SharedDictionaryService dictionary;
  private final AiProperties properties;
  private final AiMetrics metrics;
  private final Clock clock;
  private final MonotonicClock monotonicClock;

  public AiGenerationCoordinator(
      GenerationCoordinatorRepository generations,
      SharedDictionaryService dictionary,
      AiProperties properties,
      AiMetrics metrics,
      Clock clock,
      MonotonicClock monotonicClock) {
    this.generations = generations;
    this.dictionary = dictionary;
    this.properties = properties;
    this.metrics = metrics;
    this.clock = clock;
    this.monotonicClock = monotonicClock;
  }

  @Transactional
  public Optional<GenerationCoordinatorRepository.GenerationLease> claim(DictionaryKey key) {
    UUID attemptId = UUID.randomUUID();
    Instant now = clock.instant();
    Optional<GenerationCoordinatorRepository.GenerationLease> existing = generations.find(key);
    Optional<GenerationCoordinatorRepository.GenerationLease> acquired =
        generations.tryAcquire(key, attemptId, now, now.plus(properties.generationLease()));
    if (acquired.isPresent()
        && existing.isPresent()
        && existing.get().leaseUntil() != null
        && !existing.get().leaseUntil().isAfter(now)
        && "OWNED".equals(existing.get().status())) {
      metrics.leaseTakeover();
    }
    return acquired;
  }

  public Optional<ApprovedDictionaryContent> awaitExisting(DictionaryKey key) {
    long deadline = monotonicClock.nanoTime() + properties.waitingDeadline().toNanos();
    long backoff = properties.pollingBackoff().toNanos();
    while (monotonicClock.nanoTime() < deadline) {
      if (Thread.currentThread().isInterrupted()) {
        throw new BusinessException(ErrorCode.AI_GENERATION_IN_PROGRESS);
      }
      Optional<ApprovedDictionaryContent> found = dictionary.lookup(key);
      if (found.isPresent()) {
        return found;
      }
      Optional<GenerationCoordinatorRepository.GenerationLease> lease = generations.find(key);
      if (lease.isEmpty() || !"OWNED".equals(lease.get().status())) {
        return dictionary.lookup(key);
      }
      LockSupport.parkNanos(backoff);
    }
    return dictionary.lookup(key);
  }

  @Transactional
  public boolean complete(
      DictionaryKey key, GenerationCoordinatorRepository.GenerationLease lease) {
    return generations.complete(key, lease.attemptId(), lease.fencingToken(), clock.instant());
  }

  @Transactional
  public boolean renew(DictionaryKey key, GenerationCoordinatorRepository.GenerationLease lease) {
    Instant now = clock.instant();
    return generations.renew(
        key, lease.attemptId(), lease.fencingToken(), now, now.plus(properties.generationLease()));
  }

  @Transactional
  public void fail(DictionaryKey key, GenerationCoordinatorRepository.GenerationLease lease) {
    generations.fail(key, lease.attemptId(), lease.fencingToken(), clock.instant());
  }
}
