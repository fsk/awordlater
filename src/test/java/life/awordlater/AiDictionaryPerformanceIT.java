package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.ai.cache.SharedDictionaryCache;
import life.awordlater.ai.model.DictionaryExample;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.PartOfSpeech;
import life.awordlater.ai.model.VocabularyEntryType;
import life.awordlater.ai.provider.DictionaryGenerationResult;
import life.awordlater.ai.provider.MockAiControl;
import life.awordlater.ai.service.SharedDictionaryService;
import life.awordlater.usage.MembershipFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@ActiveProfiles("test")
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class AiDictionaryPerformanceIT {

  private static final Logger LOG = LoggerFactory.getLogger(AiDictionaryPerformanceIT.class);

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired MockAiControl mockAi;
  @Autowired SharedDictionaryCache cache;
  @Autowired SharedDictionaryService dictionary;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    mockAi.reset();
    cache.invalidateAll();
    jdbc.update("delete from shared_dictionary_reports");
    jdbc.update("update shared_dictionary_entries set current_version_id = null");
    jdbc.update("delete from shared_dictionary_examples");
    jdbc.update("delete from shared_dictionary_relations");
    jdbc.update("delete from shared_dictionary_meanings");
    jdbc.update("delete from shared_dictionary_versions");
    jdbc.update("delete from shared_dictionary_generations");
    jdbc.update("delete from shared_dictionary_entries");
    jdbc.update("delete from ai_quota_reservations");
    jdbc.update("delete from ai_usage_daily");
    http = new AiHttpSupport(rest, mapper, jdbc, port);
  }

  @Test
  void measuresCacheDatabaseAndGenerationLookups() throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode generated =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("abandon"),
            owner.token(),
            HttpStatus.OK);
    assertThat(generated.get("status").asText()).isEqualTo("COMPLETED");

    sample("cacheHit", 5, 40, () -> complete(owner, "abandon"));
    cache.invalidateAll();
    sample("postgresHit", 5, 40, () -> complete(owner, "abandon"));

    sample(
        "generation",
        1,
        8,
        new java.util.concurrent.atomic.AtomicInteger(),
        index -> {
          String word = "gen" + index;
          mockAi.register(new DictionaryKey(word, "en", "tr"), fixture(word));
          complete(owner, word);
        });

    seed(100);
    cache.invalidateAll();
    sample("postgresHitAfter100", 3, 20, () -> complete(owner, "seed1"));
    LOG.info(
        "MEASURE dictionarySize entries={} cacheHits={} cacheMisses={}",
        jdbc.queryForObject("select count(*) from shared_dictionary_entries", Integer.class),
        cache.hits(),
        cache.misses());
  }

  private void sample(String name, int warmup, int samples, ThrowingRunnable action)
      throws Exception {
    sample(
        name,
        warmup,
        samples,
        new java.util.concurrent.atomic.AtomicInteger(),
        ignored -> action.run());
  }

  private void sample(
      String name,
      int warmup,
      int samples,
      java.util.concurrent.atomic.AtomicInteger index,
      IndexedAction action)
      throws Exception {
    for (int i = 0; i < warmup; i++) {
      action.run(index.getAndIncrement());
    }
    List<Long> nanos = new ArrayList<>();
    for (int i = 0; i < samples; i++) {
      long started = System.nanoTime();
      action.run(index.getAndIncrement());
      nanos.add(System.nanoTime() - started);
    }
    nanos.sort(Long::compareTo);
    LOG.info(
        "MEASURE ai {} warmup={} samples={} p50Ms={} p95Ms={} p99Ms={}",
        name,
        warmup,
        samples,
        millis(percentile(nanos, 0.50)),
        millis(percentile(nanos, 0.95)),
        millis(percentile(nanos, 0.99)));
  }

  private void complete(AiHttpSupport.Account owner, String word) throws Exception {
    http.post(
        "/v1/ai/dictionary/complete", AiHttpSupport.complete(word), owner.token(), HttpStatus.OK);
  }

  private void seed(int count) {
    for (int i = 1; i <= count; i++) {
      String word = "seed" + i;
      dictionary.publish(
          new DictionaryKey(word, "en", "tr"),
          word,
          VocabularyEntryType.WORD,
          List.of(
              new DictionaryMeaning(
                  "anlam",
                  PartOfSpeech.NOUN,
                  List.of(),
                  List.of(),
                  List.of(),
                  List.of(),
                  List.of(new DictionaryExample("Example.", "Örnek.")))),
          "MOCK",
          "MOCK");
    }
  }

  private AiHttpSupport.Account premium() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    return owner;
  }

  private static DictionaryGenerationResult fixture(String word) {
    return DictionaryGenerationResult.generated(
        word,
        VocabularyEntryType.WORD,
        List.of(
            new DictionaryMeaning(
                "anlam",
                PartOfSpeech.NOUN,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new DictionaryExample("Example.", "Örnek.")))));
  }

  private static long percentile(List<Long> sorted, double percentile) {
    int index = Math.min(sorted.size() - 1, (int) Math.ceil(percentile * sorted.size()) - 1);
    return sorted.get(Math.max(0, index));
  }

  private static String millis(long nanos) {
    return String.format("%.3f", nanos / 1_000_000.0);
  }

  @FunctionalInterface
  private interface ThrowingRunnable {
    void run() throws Exception;
  }

  @FunctionalInterface
  private interface IndexedAction {
    void run(int index) throws Exception;
  }
}
