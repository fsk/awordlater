package life.awordlater.ai.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import life.awordlater.ai.configuration.AiProperties;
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
  private final Clock clock;

  public AiGenerationCoordinator(
      GenerationCoordinatorRepository generations,
      SharedDictionaryService dictionary,
      AiProperties properties,
      Clock clock) {
    this.generations = generations;
    this.dictionary = dictionary;
    this.properties = properties;
    this.clock = clock;
  }

  @Transactional
  public Optional<GenerationCoordinatorRepository.GenerationLease> claim(DictionaryKey key) {
    UUID attemptId = UUID.randomUUID();
    Instant now = clock.instant();
    return generations.tryAcquire(key, attemptId, now, now.plus(properties.generationLease()));
  }

  public Optional<ApprovedDictionaryContent> awaitExisting(DictionaryKey key) {
    Instant deadline = clock.instant().plus(properties.waitingDeadline());
    long backoff = properties.pollingBackoff().toNanos();
    while (clock.instant().isBefore(deadline)) {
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
  public void fail(DictionaryKey key, GenerationCoordinatorRepository.GenerationLease lease) {
    generations.fail(key, lease.attemptId(), lease.fencingToken(), clock.instant());
  }
}
