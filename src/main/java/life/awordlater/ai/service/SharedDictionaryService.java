package life.awordlater.ai.service;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.ai.cache.SharedDictionaryCache;
import life.awordlater.ai.model.ApprovedDictionaryContent;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.VocabularyEntryType;
import life.awordlater.ai.repository.SharedDictionaryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class SharedDictionaryService {

  private final SharedDictionaryRepository dictionary;
  private final SharedDictionaryCache cache;
  private final Clock clock;

  public SharedDictionaryService(
      SharedDictionaryRepository dictionary, SharedDictionaryCache cache, Clock clock) {
    this.dictionary = dictionary;
    this.cache = cache;
    this.clock = clock;
  }

  @Transactional(readOnly = true)
  public Optional<ApprovedDictionaryContent> lookup(DictionaryKey key) {
    long freshness = dictionary.freshnessToken(key);
    ApprovedDictionaryContent cached = cache.get(key, freshness);
    if (cached != null) {
      return Optional.of(cached);
    }
    Optional<ApprovedDictionaryContent> stored = dictionary.findApproved(key);
    stored.ifPresent(content -> cache.put(key, content));
    return stored;
  }

  @Transactional
  public ApprovedDictionaryContent publish(
      DictionaryKey key,
      String displayWord,
      VocabularyEntryType entryType,
      List<DictionaryMeaning> meanings,
      String generator,
      String validator) {
    ApprovedDictionaryContent published =
        dictionary.publish(
            key, displayWord, entryType, meanings, generator, validator, clock.instant());
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            cache.invalidate(key);
            cache.put(key, published);
          }
        });
    return published;
  }

  @Transactional
  public void invalidate(UUID entryId) {
    dictionary.invalidate(entryId, clock.instant());
    dictionary
        .keyOf(entryId)
        .ifPresent(
            key ->
                TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                      @Override
                      public void afterCommit() {
                        cache.invalidate(key);
                      }
                    }));
  }

  public Optional<UUID> versionId(UUID entryId, int version) {
    return dictionary.versionId(entryId, version);
  }

  public boolean versionBelongsToEntry(UUID entryId, UUID versionId) {
    return dictionary.versionBelongsToEntry(entryId, versionId);
  }
}
