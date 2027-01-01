package life.awordlater.ai.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import life.awordlater.ai.configuration.AiProperties;
import life.awordlater.ai.model.ApprovedDictionaryContent;
import life.awordlater.ai.model.DictionaryExample;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.PartOfSpeech;
import life.awordlater.ai.model.VocabularyEntryType;
import org.junit.jupiter.api.Test;

class SharedDictionaryCacheTest {

  @Test
  void freshnessMismatchAndTickerExpirationMissWithoutServingStaleContent() {
    FakeTicker ticker = new FakeTicker();
    SharedDictionaryCache cache = new SharedDictionaryCache(properties(), ticker);
    DictionaryKey key = new DictionaryKey("abandon", "en", "tr");
    ApprovedDictionaryContent content = content(1L);
    cache.put(key, content);
    assertThat(cache.get(key, 1L)).isEqualTo(content);
    assertThat(cache.get(key, 2L)).isNull();
    cache.put(key, content);
    ticker.advance(Duration.ofMinutes(31));
    assertThat(cache.get(key, 1L)).isNull();
  }

  @Test
  void cachedContentIsImmutableAndIndependentOfCallerMutation() {
    SharedDictionaryCache cache = new SharedDictionaryCache(properties(), Ticker.systemTicker());
    DictionaryKey key = new DictionaryKey("book", "en", "tr");
    ApprovedDictionaryContent content = content(4L);
    cache.put(key, content);
    ApprovedDictionaryContent cached = cache.get(key, 4L);
    assertThat(cached.meanings()).isUnmodifiable();
    cache.invalidate(key);
    assertThat(cache.get(key, 4L)).isNull();
    cache.put(key, content);
    cache.invalidateAll();
    assertThat(cache.get(key, 4L)).isNull();
    assertThat(cache.hits()).isGreaterThanOrEqualTo(1);
    assertThat(cache.misses()).isGreaterThanOrEqualTo(1);
  }

  private static AiProperties properties() {
    return new AiProperties(
        true,
        "mock",
        "mock",
        Duration.ofSeconds(8),
        1,
        100,
        Duration.ofMinutes(30),
        Duration.ofSeconds(20),
        Duration.ofSeconds(30),
        Duration.ofSeconds(8),
        Duration.ofMillis(40),
        20,
        4,
        8);
  }

  private static ApprovedDictionaryContent content(long freshness) {
    return new ApprovedDictionaryContent(
        UUID.randomUUID(),
        UUID.randomUUID(),
        1,
        "abandon",
        "en",
        "tr",
        VocabularyEntryType.WORD,
        List.of(
            new DictionaryMeaning(
                "terk etmek",
                PartOfSpeech.VERB,
                List.of("leave"),
                List.of(),
                List.of(),
                List.of(),
                List.of(new DictionaryExample("They left.", "Gittiler.")))),
        freshness,
        life.awordlater.ai.model.ContentOrigin.MOCK);
  }

  private static final class FakeTicker implements Ticker {
    private final AtomicLong nanos = new AtomicLong();

    @Override
    public long read() {
      return nanos.get();
    }

    void advance(Duration duration) {
      nanos.addAndGet(duration.toNanos());
    }
  }
}
