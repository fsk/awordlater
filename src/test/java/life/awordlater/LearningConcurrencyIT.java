package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.learning.service.ObjectiveOutcomeService;
import life.awordlater.usage.MembershipFixtures;
import life.awordlater.word.VocabularyFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpMethod;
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
class LearningConcurrencyIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired ObjectiveOutcomeService outcomes;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    http = new AiHttpSupport(rest, mapper, jdbc, port);
  }

  @Test
  void concurrentNextCardsStayUniqueWithinTheCycle() throws Exception {
    assertConcurrentDistinct(2);
    assertConcurrentDistinct(8);
    assertConcurrentDistinct(20);
  }

  @Test
  void concurrentSpacedNextCardsStayDistinctWhenVocabularyAllows() throws Exception {
    concurrentSpaced(3);
    concurrentSpaced(10);
    concurrentSpaced(20);
  }

  private void concurrentSpaced(int workers) throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, workers);
    List<JsonNode> results =
        race(
            workers,
            () ->
                http.post(
                    "/v1/learning/flashcards/next",
                    Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
                    owner.token(),
                    HttpStatus.OK));
    Set<String> words = new HashSet<>();
    for (JsonNode result : results) {
      assertThat(result.get("status").asText()).isEqualTo("DELIVERED");
      assertThat(words.add(result.get("wordId").asText())).isTrue();
    }
    assertThat(words).hasSize(workers);
  }

  @Test
  void concurrentIdenticalRequestIdsCreateOneInteraction() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 5);
    UUID requestId = UUID.randomUUID();
    List<JsonNode> results =
        race(
            8,
            () ->
                http.post(
                    "/v1/learning/flashcards/next",
                    Map.of("requestId", requestId, "mode", "RANDOM"),
                    owner.token(),
                    HttpStatus.OK));
    Set<String> interactions = new HashSet<>();
    Set<String> words = new HashSet<>();
    for (JsonNode result : results) {
      interactions.add(result.get("interactionId").asText());
      words.add(result.get("wordId").asText());
    }
    assertThat(interactions).hasSize(1);
    assertThat(words).hasSize(1);
    Integer rows =
        jdbc.queryForObject(
            "select count(*) from learning_interactions where owner_id = ?",
            Integer.class,
            owner.id());
    assertThat(rows).isEqualTo(1);
  }

  @Test
  void duplicateAndContradictoryAssessmentsStayIdempotent() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 1);
    JsonNode card =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    String path = "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment";
    List<Integer> same =
        raceStatus(6, () -> status(path, Map.of("result", "REMEMBERED"), owner.token()));
    assertThat(same).containsOnly(200);
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where owner_id = ?", Integer.class, owner.id());
    assertThat(history).isEqualTo(1);
    Integer remembered =
        jdbc.queryForObject(
            "select remembered_count from learning_progress where owner_id = ?",
            Integer.class,
            owner.id());
    assertThat(remembered).isEqualTo(1);
    http.exchange(
        path,
        HttpMethod.POST,
        Map.of("result", "NOT_REMEMBERED"),
        owner.token(),
        HttpStatus.CONFLICT);
  }

  @Test
  void concurrentLearnedMarkAndSelectionExcludeTheWord() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 2);
    UUID wordId =
        UUID.fromString(
            http.get("/v1/words", owner.token(), HttpStatus.OK)
                .get("items")
                .get(0)
                .get("id")
                .asText());
    raceStatus(
        2,
        new ThrowingInt[] {
          () ->
              statusPut("/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token()),
          () ->
              status(
                  "/v1/learning/flashcards/next",
                  Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
                  owner.token())
        });
    JsonNode later =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    if ("DELIVERED".equals(later.get("status").asText())) {
      assertThat(later.get("wordId").asText()).isNotEqualTo(wordId.toString());
    }
    Integer learned =
        jdbc.queryForObject(
            "select count(*) from words where id = ? and learned_at is not null",
            Integer.class,
            wordId);
    assertThat(learned).isEqualTo(1);
  }

  @Test
  void concurrentRecycleAndSelectionDoNotDeliverTheRecycledWordAfterwards() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 2);
    UUID wordId =
        UUID.fromString(
            http.get("/v1/words", owner.token(), HttpStatus.OK)
                .get("items")
                .get(0)
                .get("id")
                .asText());
    raceStatus(
        2,
        new ThrowingInt[] {
          () -> {
            try {
              http.exchange(
                  "/v1/words/" + wordId,
                  HttpMethod.DELETE,
                  null,
                  owner.token(),
                  HttpStatus.NO_CONTENT);
              return 204;
            } catch (AssertionError error) {
              return 0;
            }
          },
          () ->
              status(
                  "/v1/learning/flashcards/next",
                  Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
                  owner.token())
        });
    JsonNode later =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    if ("DELIVERED".equals(later.get("status").asText())) {
      assertThat(later.get("wordId").asText()).isNotEqualTo(wordId.toString());
    }
    Integer recycled =
        jdbc.queryForObject(
            "select count(*) from words where id = ? and deleted_at is not null",
            Integer.class,
            wordId);
    assertThat(recycled).isEqualTo(1);
  }

  @Test
  void concurrentMembershipDowngradeRejectsSpacedModeAfterwards() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 2);
    raceStatus(
        2,
        new ThrowingInt[] {
          () -> {
            jdbc.update(
                """
                update subscriptions
                set status = 'EXPIRED', auto_renew_enabled = false,
                    expires_at = now() - interval '1 day'
                where owner_id = ?
                """,
                owner.id());
            jdbc.update(
                """
                update subscription_transactions
                set coverage_end_at = now() - interval '1 day'
                where owner_id = ?
                """,
                owner.id());
            return 204;
          },
          () ->
              status(
                  "/v1/learning/flashcards/next",
                  Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
                  owner.token())
        });
    http.exchange(
        "/v1/learning/flashcards/next",
        HttpMethod.POST,
        Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
        owner.token(),
        HttpStatus.FORBIDDEN);
    JsonNode random =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    assertThat(random.get("status").asText()).isIn("DELIVERED", "EMPTY");
  }

  @Test
  void concurrentContradictoryAssessmentsApplyOnce() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 1);
    JsonNode card =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    String path = "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment";
    List<Integer> statuses =
        raceStatus(
            2,
            new ThrowingInt[] {
              () -> status(path, Map.of("result", "REMEMBERED"), owner.token()),
              () -> status(path, Map.of("result", "NOT_REMEMBERED"), owner.token())
            });
    assertThat(statuses).containsExactlyInAnyOrder(200, 409);
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where owner_id = ?", Integer.class, owner.id());
    assertThat(history).isEqualTo(1);
  }

  @Test
  void concurrentRestoreAndSelectionKeepTheRestoredWordEligible() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 2);
    UUID wordId =
        UUID.fromString(
            http.get("/v1/words", owner.token(), HttpStatus.OK)
                .get("items")
                .get(0)
                .get("id")
                .asText());
    http.exchange(
        "/v1/words/" + wordId, HttpMethod.DELETE, null, owner.token(), HttpStatus.NO_CONTENT);
    raceStatus(
        2,
        new ThrowingInt[] {
          () -> {
            try {
              http.post("/v1/words/" + wordId + "/restore", Map.of(), owner.token(), HttpStatus.OK);
              return 200;
            } catch (Exception exception) {
              return 0;
            }
          },
          () ->
              status(
                  "/v1/learning/flashcards/next",
                  Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
                  owner.token())
        });
    Integer recycled =
        jdbc.queryForObject(
            "select count(*) from words where id = ? and deleted_at is not null",
            Integer.class,
            wordId);
    assertThat(recycled).isZero();
    JsonNode later =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    if ("DELIVERED".equals(later.get("status").asText())) {
      Integer deleted =
          jdbc.queryForObject(
              "select count(*) from words where id = ? and deleted_at is not null",
              Integer.class,
              UUID.fromString(later.get("wordId").asText()));
      assertThat(deleted).isZero();
    }
  }

  @Test
  void concurrentPermanentDeletionAndSelectionDoNotDeliverTheDeletedWord() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 2);
    UUID wordId =
        UUID.fromString(
            http.get("/v1/words", owner.token(), HttpStatus.OK)
                .get("items")
                .get(0)
                .get("id")
                .asText());
    http.exchange(
        "/v1/words/" + wordId, HttpMethod.DELETE, null, owner.token(), HttpStatus.NO_CONTENT);
    raceStatus(
        2,
        new ThrowingInt[] {
          () -> {
            try {
              http.exchange(
                  "/v1/words/" + wordId + "/permanent",
                  HttpMethod.DELETE,
                  null,
                  owner.token(),
                  HttpStatus.NO_CONTENT);
              return 204;
            } catch (AssertionError error) {
              return 0;
            }
          },
          () ->
              status(
                  "/v1/learning/flashcards/next",
                  Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
                  owner.token())
        });
    Integer remaining =
        jdbc.queryForObject("select count(*) from words where id = ?", Integer.class, wordId);
    assertThat(remaining).isZero();
    JsonNode later =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    if ("DELIVERED".equals(later.get("status").asText())) {
      assertThat(later.get("wordId").asText()).isNotEqualTo(wordId.toString());
    }
  }

  @Test
  void concurrentVocabularyEditAndAssessmentKeepOneHistoryRow() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 1);
    JsonNode card =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    UUID wordId = UUID.fromString(card.get("wordId").asText());
    raceStatus(
        2,
        new ThrowingInt[] {
          () -> {
            try {
              http.put(
                  "/v1/words/" + wordId,
                  VocabularyFixtures.update("word0", "yeni"),
                  owner.token(),
                  HttpStatus.OK);
              return 200;
            } catch (Exception exception) {
              return 0;
            }
          },
          () ->
              status(
                  "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
                  Map.of("result", "REMEMBERED"),
                  owner.token())
        });
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where owner_id = ?", Integer.class, owner.id());
    assertThat(history).isEqualTo(1);
    Integer words =
        jdbc.queryForObject(
            "select count(*) from words where id = ? and owner_id = ?",
            Integer.class,
            wordId,
            owner.id());
    assertThat(words).isEqualTo(1);
  }

  @Test
  void concurrentMembershipUpgradeEnablesSpacedModeAfterwards() throws Exception {
    AiHttpSupport.Account owner = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    http.post(
        "/v1/words", VocabularyFixtures.payload("beta", "b"), owner.token(), HttpStatus.CREATED);
    raceStatus(
        2,
        new ThrowingInt[] {
          () -> {
            MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
            return 204;
          },
          () ->
              status(
                  "/v1/learning/flashcards/next",
                  Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
                  owner.token())
        });
    JsonNode spaced =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(spaced.get("status").asText()).isIn("DELIVERED", "NO_DUE");
  }

  @Test
  void concurrentLanguageRetentionAndSelectionHonorTheRetainedPair() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    http.post(
        "/v1/words",
        Map.of(
            "word",
            "abandon",
            "sourceLanguage",
            "en",
            "targetLanguage",
            "tr",
            "meanings",
            List.of(Map.of("meaning", "terk"))),
        owner.token(),
        HttpStatus.CREATED);
    http.post(
        "/v1/words",
        Map.of(
            "word",
            "Haus",
            "sourceLanguage",
            "de",
            "targetLanguage",
            "fr",
            "meanings",
            List.of(Map.of("meaning", "maison"))),
        owner.token(),
        HttpStatus.CREATED);
    jdbc.update(
        """
        update subscriptions
        set status = 'EXPIRED', auto_renew_enabled = false, expires_at = now() - interval '1 day'
        where owner_id = ?
        """,
        owner.id());
    jdbc.update(
        """
        update subscription_transactions
        set coverage_end_at = now() - interval '1 day'
        where owner_id = ?
        """,
        owner.id());
    raceStatus(
        2,
        new ThrowingInt[] {
          () -> retain(owner.token()),
          () ->
              status(
                  "/v1/learning/flashcards/next",
                  Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
                  owner.token())
        });
    JsonNode later =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    assertThat(later.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(later.get("word").asText()).isEqualTo("abandon");
  }

  @Test
  void concurrentFinalEligibleWordAndCycleRolloverStayUnique() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 2);
    http.post(
        "/v1/learning/flashcards/next",
        Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
        owner.token(),
        HttpStatus.OK);
    List<JsonNode> last =
        race(
            2,
            () ->
                http.post(
                    "/v1/learning/flashcards/next",
                    Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
                    owner.token(),
                    HttpStatus.OK));
    Set<String> words = new HashSet<>();
    for (JsonNode result : last) {
      assertThat(result.get("status").asText()).isEqualTo("DELIVERED");
      assertThat(words.add(result.get("wordId").asText())).isTrue();
    }
    Integer interactions =
        jdbc.queryForObject(
            "select count(*) from learning_interactions where owner_id = ?",
            Integer.class,
            owner.id());
    assertThat(interactions).isEqualTo(3);
  }

  @Test
  void concurrentDeviceRevocationRejectsLaterLearning() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 1);
    raceStatus(
        2,
        new ThrowingInt[] {
          () -> {
            jdbc.update("delete from sessions where owner_id = ?", owner.id());
            jdbc.update(
                "update devices set revoked_at = registered_at where owner_id = ?", owner.id());
            return 204;
          },
          () ->
              status(
                  "/v1/learning/flashcards/next",
                  Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
                  owner.token())
        });
    http.exchange(
        "/v1/learning/flashcards/next",
        HttpMethod.POST,
        Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
        owner.token(),
        HttpStatus.UNAUTHORIZED);
  }

  @Test
  void concurrentReactivationRequestsStayIdempotent() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    http.post(
        "/v1/words",
        VocabularyFixtures.payload("react", "anlam"),
        owner.token(),
        HttpStatus.CREATED);
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    http.exchange(
        "/v1/words/" + wordId + "/learned",
        HttpMethod.PUT,
        Map.of("learned", true),
        owner.token(),
        HttpStatus.OK);
    raceStatus(
        8,
        () -> {
          http.exchange(
              "/v1/words/" + wordId + "/learned",
              HttpMethod.PUT,
              Map.of("learned", false),
              owner.token(),
              HttpStatus.OK);
          return 200;
        });
    Map<String, Object> word =
        jdbc.queryForMap("select learned_at, learning_revision from words where id = ?", wordId);
    assertThat(word.get("learned_at")).isNull();
    Boolean pending =
        jdbc.queryForObject(
            "select reactivation_pending from learning_progress where word_id = ?",
            Boolean.class,
            wordId);
    assertThat(pending).isTrue();
    Integer progress =
        jdbc.queryForObject(
            "select count(*) from learning_progress where word_id = ?", Integer.class, wordId);
    assertThat(progress).isEqualTo(1);
  }

  @Test
  void concurrentObjectiveDaysInsertOnce() throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, 1);
    UUID wordId =
        UUID.fromString(
            http.get("/v1/words", owner.token(), HttpStatus.OK)
                .get("items")
                .get(0)
                .get("id")
                .asText());
    raceStatus(
        8,
        () -> {
          outcomes.recordCorrect(owner.id(), wordId, "TEST", UUID.randomUUID());
          return 200;
        });
    Integer days =
        jdbc.queryForObject(
            "select count(*) from learning_objective_days where word_id = ?",
            Integer.class,
            wordId);
    assertThat(days).isEqualTo(1);
  }

  private void assertConcurrentDistinct(int workers) throws Exception {
    AiHttpSupport.Account owner = http.register();
    addWords(owner, workers);
    List<JsonNode> results =
        race(
            workers,
            () ->
                http.post(
                    "/v1/learning/flashcards/next",
                    Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
                    owner.token(),
                    HttpStatus.OK));
    Set<String> words = new HashSet<>();
    for (JsonNode result : results) {
      assertThat(result.get("status").asText()).isEqualTo("DELIVERED");
      assertThat(words.add(result.get("wordId").asText())).isTrue();
    }
    assertThat(words).hasSize(workers);
    Integer interactions =
        jdbc.queryForObject(
            "select count(*) from learning_interactions where owner_id = ?",
            Integer.class,
            owner.id());
    assertThat(interactions).isEqualTo(workers);
  }

  private void addWords(AiHttpSupport.Account owner, int count) throws Exception {
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    for (int i = 0; i < count; i++) {
      http.post(
          "/v1/words",
          VocabularyFixtures.payload("word" + i, "anlam"),
          owner.token(),
          HttpStatus.CREATED);
    }
  }

  private int status(String path, Object body, String token) {
    try {
      var response = http.exchange(path, HttpMethod.POST, body, token, HttpStatus.OK);
      return response.getStatusCode().value();
    } catch (AssertionError error) {
      try {
        var conflict = http.exchange(path, HttpMethod.POST, body, token, HttpStatus.CONFLICT);
        return conflict.getStatusCode().value();
      } catch (AssertionError ignored) {
        return 0;
      }
    }
  }

  private int retain(String token) {
    try {
      http.exchange(
          "/v1/me/language-pair",
          HttpMethod.POST,
          Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
          token,
          HttpStatus.NO_CONTENT);
      return 204;
    } catch (AssertionError error) {
      return 0;
    }
  }

  private int statusPut(String path, Object body, String token) {
    try {
      http.put(path, body, token, HttpStatus.OK);
      return 200;
    } catch (Exception exception) {
      return 0;
    }
  }

  private List<JsonNode> race(int workers, ThrowingNode action) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    try {
      List<Future<JsonNode>> futures = new ArrayList<>();
      for (int i = 0; i < workers; i++) {
        futures.add(
            pool.submit(
                () -> {
                  start.await(10, TimeUnit.SECONDS);
                  return action.get();
                }));
      }
      start.countDown();
      List<JsonNode> results = new ArrayList<>();
      for (Future<JsonNode> future : futures) {
        results.add(future.get());
      }
      return results;
    } finally {
      pool.shutdownNow();
    }
  }

  private List<Integer> raceStatus(int workers, ThrowingInt action) throws Exception {
    ThrowingInt[] actions = new ThrowingInt[workers];
    for (int i = 0; i < workers; i++) {
      actions[i] = action;
    }
    return raceStatus(workers, actions);
  }

  private List<Integer> raceStatus(int workers, ThrowingInt[] actions) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    try {
      List<Future<Integer>> futures = new ArrayList<>();
      for (ThrowingInt action : actions) {
        futures.add(
            pool.submit(
                () -> {
                  start.await(10, TimeUnit.SECONDS);
                  return action.get();
                }));
      }
      start.countDown();
      List<Integer> results = new ArrayList<>();
      for (Future<Integer> future : futures) {
        results.add(future.get());
      }
      return results;
    } finally {
      pool.shutdownNow();
    }
  }

  @FunctionalInterface
  private interface ThrowingNode {
    JsonNode get() throws Exception;
  }

  @FunctionalInterface
  private interface ThrowingInt {
    int get() throws Exception;
  }
}
