package life.awordlater.ai.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import java.util.concurrent.atomic.AtomicLong;
import life.awordlater.ai.configuration.AiProperties;
import life.awordlater.ai.model.ApprovedDictionaryContent;
import life.awordlater.ai.model.DictionaryKey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class SharedDictionaryCache {

  private final Cache<DictionaryKey, ApprovedDictionaryContent> cache;
  private final AtomicLong hits = new AtomicLong();
  private final AtomicLong misses = new AtomicLong();

  @Autowired
  public SharedDictionaryCache(AiProperties properties) {
    this(properties, Ticker.systemTicker());
  }

  SharedDictionaryCache(AiProperties properties, Ticker ticker) {
    this.cache =
        Caffeine.newBuilder()
            .maximumSize(properties.cacheMaximumSize())
            .expireAfterWrite(properties.cacheExpiration())
            .ticker(ticker)
            .recordStats()
            .build();
  }

  public ApprovedDictionaryContent get(DictionaryKey key, long freshnessToken) {
    ApprovedDictionaryContent cached = cache.getIfPresent(key);
    if (cached == null || cached.freshnessToken() != freshnessToken) {
      misses.incrementAndGet();
      if (cached != null) {
        cache.invalidate(key);
      }
      return null;
    }
    hits.incrementAndGet();
    return cached;
  }

  public void put(DictionaryKey key, ApprovedDictionaryContent content) {
    cache.put(key, content);
  }

  public void invalidate(DictionaryKey key) {
    cache.invalidate(key);
  }

  public void invalidateAll() {
    cache.invalidateAll();
  }

  public long hits() {
    return hits.get();
  }

  public long misses() {
    return misses.get();
  }
}
