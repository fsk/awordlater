package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.device.DeviceAuthFixtures;
import life.awordlater.usage.MembershipFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
class VocabularyConcurrencyIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;

  @Test
  void concurrentIdenticalNormalizedWordsPersistOnceAndChargeOnce() throws Exception {
    Account owner = register();
    List<Integer> statuses = race(8, () -> createStatus(owner.token, "Abandon", "en", "tr"));
    assertThat(statuses.stream().filter(status -> status == 201).count()).isEqualTo(1);
    assertThat(statuses.stream().filter(status -> status == 409).count()).isEqualTo(7);
    assertThat(wordCount(owner.ownerId)).isEqualTo(1);
    assertThat(additions(owner.ownerId)).isEqualTo(1);
  }

  @Test
  void concurrentFirstFreeWordsWithDifferentPairsSelectOnePair() throws Exception {
    Account owner = register();
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      Future<Integer> first =
          pool.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return createStatus(owner.token, "abandon", "en", "tr");
              });
      Future<Integer> second =
          pool.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return createStatus(owner.token, "Haus", "de", "fr");
              });
      start.countDown();
      List<Integer> statuses = List.of(first.get(), second.get());
      assertThat(statuses).contains(201);
      assertThat(statuses.stream().filter(status -> status == 201).count()).isEqualTo(1);
      assertThat(wordCount(owner.ownerId)).isEqualTo(1);
      Integer pairs =
          jdbc.queryForObject(
              "select count(*) from account_language_pairs where owner_id = ?",
              Integer.class,
              owner.ownerId);
      assertThat(pairs).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void sameWordOnDifferentAccountsRemainsIndependent() throws Exception {
    Account first = register();
    Account second = register();
    assertThat(createStatus(first.token, "abandon", "en", "tr")).isEqualTo(201);
    assertThat(createStatus(second.token, "abandon", "en", "tr")).isEqualTo(201);
    assertThat(wordCount(first.ownerId)).isEqualTo(1);
    assertThat(wordCount(second.ownerId)).isEqualTo(1);
  }

  @Test
  void sameWordOnDifferentLanguagePairsRemainsDistinctForPremium() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.ownerId);
    List<Integer> statuses =
        race(
            2,
            new ThrowingIntSupplier[] {
              () -> createStatus(owner.token, "abandon", "en", "tr"),
              () -> createStatus(owner.token, "abandon", "en", "fr")
            });
    assertThat(statuses).containsExactlyInAnyOrder(201, 201);
    assertThat(wordCount(owner.ownerId)).isEqualTo(2);
    assertThat(additions(owner.ownerId)).isEqualTo(2);
  }

  @Test
  void concurrentInsertAndRestoreKeepOneActiveIdentity() throws Exception {
    Account owner = register();
    String wordId = createId(owner.token, "abandon", "en", "tr");
    assertThat(deleteStatus("/v1/words/" + wordId, owner.token)).isEqualTo(204);
    List<Integer> statuses =
        race(
            2,
            new ThrowingIntSupplier[] {
              () -> createStatus(owner.token, "abandon", "en", "tr"),
              () -> postStatus("/v1/words/" + wordId + "/restore", Map.of(), owner.token)
            });
    assertThat(statuses).allMatch(status -> status == 200 || status == 409);
    Integer active =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ? and deleted_at is null",
            Integer.class,
            owner.ownerId);
    assertThat(active).isEqualTo(1);
    assertThat(wordCount(owner.ownerId)).isEqualTo(1);
    assertThat(additions(owner.ownerId)).isEqualTo(1);
  }

  @Test
  void concurrentRestoreAndPermanentDeletionLeaveOneOutcome() throws Exception {
    Account owner = register();
    String wordId = createId(owner.token, "abandon", "en", "tr");
    assertThat(deleteStatus("/v1/words/" + wordId, owner.token)).isEqualTo(204);
    List<Integer> statuses =
        race(
            2,
            new ThrowingIntSupplier[] {
              () -> postStatus("/v1/words/" + wordId + "/restore", Map.of(), owner.token),
              () -> deleteStatus("/v1/words/" + wordId + "/permanent", owner.token)
            });
    assertThat(statuses).allMatch(status -> status == 200 || status == 204 || status == 404);
    Integer remaining = wordCount(owner.ownerId);
    assertThat(remaining).isIn(0, 1);
    if (remaining == 1) {
      Integer active =
          jdbc.queryForObject(
              "select count(*) from words where id = ? and deleted_at is null",
              Integer.class,
              UUID.fromString(wordId));
      assertThat(active).isEqualTo(1);
    }
    assertThat(additions(owner.ownerId)).isEqualTo(1);
  }

  @Test
  void concurrentDuplicateAtQuotaBoundaryChargesOnce() throws Exception {
    Account owner = register();
    for (int index = 0; index < 9; index++) {
      assertThat(createStatus(owner.token, "word-" + index, "en", "tr")).isEqualTo(201);
    }
    List<Integer> statuses = race(2, () -> createStatus(owner.token, "boundary", "en", "tr"));
    assertThat(statuses.stream().filter(status -> status == 201).count()).isEqualTo(1);
    assertThat(statuses.stream().filter(status -> status == 409 || status == 429).count())
        .isEqualTo(1);
    assertThat(wordCount(owner.ownerId)).isEqualTo(10);
    assertThat(additions(owner.ownerId)).isEqualTo(10);
  }

  @Test
  void concurrentEditsToTheSameNormalizedWordRejectTheLoser() throws Exception {
    Account owner = register();
    String first = createId(owner.token, "abandon", "en", "tr");
    String second = createId(owner.token, "desert", "en", "tr");
    List<Integer> statuses =
        race(
            2,
            new ThrowingIntSupplier[] {
              () -> putStatus("/v1/words/" + first, simple("shared", "en", "tr"), owner.token),
              () -> putStatus("/v1/words/" + second, simple("Shared", "en", "tr"), owner.token)
            });
    assertThat(statuses.stream().filter(status -> status == 200).count()).isEqualTo(1);
    assertThat(statuses.stream().filter(status -> status == 409).count()).isEqualTo(1);
    Integer shared =
        jdbc.queryForObject(
            """
            select count(*) from words
            where owner_id = ? and normalized_word = 'shared' and deleted_at is null
            """,
            Integer.class,
            owner.ownerId);
    assertThat(shared).isEqualTo(1);
  }

  @Test
  void concurrentDowngradeAndForeignPairInsertPreserveStoredWords() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.ownerId);
    createId(owner.token, "abandon", "en", "tr");
    createId(owner.token, "Haus", "de", "fr");
    List<Integer> statuses =
        race(
            2,
            new ThrowingIntSupplier[] {
              () -> {
                jdbc.update(
                    """
                    update subscriptions
                    set status = 'EXPIRED', auto_renew_enabled = false,
                        expires_at = now() - interval '1 day'
                    where owner_id = ?
                    """,
                    owner.ownerId);
                return 204;
              },
              () -> createStatus(owner.token, "hola", "es", "it")
            });
    assertThat(statuses.get(1)).isIn(201, 409);
    assertThat(wordCount(owner.ownerId)).isGreaterThanOrEqualTo(2);
  }

  @Test
  void concurrentUpgradeAndForeignPairInsertStayConsistent() throws Exception {
    Account owner = register();
    createId(owner.token, "abandon", "en", "tr");
    List<Integer> statuses =
        race(
            2,
            new ThrowingIntSupplier[] {
              () -> {
                MembershipFixtures.grantMonthlyPremium(jdbc, owner.ownerId);
                return 204;
              },
              () -> createStatus(owner.token, "Haus", "de", "fr")
            });
    assertThat(statuses.get(1)).isIn(201, 409);
    Integer pairs =
        jdbc.queryForObject(
            """
            select count(distinct source_language || '->' || target_language)
            from words where owner_id = ? and source_language is not null
            """,
            Integer.class,
            owner.ownerId);
    assertThat(pairs).isBetween(1, 2);
  }

  @Test
  void concurrentPlanCreationAndWordDeletionPreserveReplayHistory() throws Exception {
    Account owner = register();
    String wordId = createId(owner.token, "abandon", "en", "tr");
    UUID planId = UUID.randomUUID();
    Instant start = Instant.now().plusSeconds(60);
    List<Integer> statuses =
        race(
            2,
            new ThrowingIntSupplier[] {
              () ->
                  putStatus(
                      "/v1/plans/" + planId,
                      Map.of("start", start.toString(), "minutes", 10, "count", 1),
                      owner.token),
              () -> deleteStatus("/v1/words/" + wordId, owner.token)
            });
    assertThat(statuses.get(0)).isIn(200, 409);
    assertThat(statuses.get(1)).isEqualTo(204);
    Integer plans =
        jdbc.queryForObject(
            "select count(*) from plans where owner_id = ?", Integer.class, owner.ownerId);
    if (plans == 1) {
      Integer events =
          jdbc.queryForObject(
              "select count(*) from plan_events where word_id = ?",
              Integer.class,
              UUID.fromString(wordId));
      assertThat(events).isGreaterThanOrEqualTo(1);
      assertThat(
              putStatus(
                  "/v1/plans/" + planId,
                  Map.of("start", start.toString(), "minutes", 10, "count", 1),
                  owner.token))
          .isEqualTo(200);
    }
  }

  @Test
  void concurrentRetainedPairSelectionKeepsOnePair() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.ownerId);
    createId(owner.token, "abandon", "en", "tr");
    createId(owner.token, "Haus", "de", "fr");
    jdbc.update(
        """
        update subscriptions
        set status = 'EXPIRED', auto_renew_enabled = false, expires_at = now() - interval '1 day'
        where owner_id = ?
        """,
        owner.ownerId);
    List<Integer> statuses =
        race(
            2,
            new ThrowingIntSupplier[] {
              () ->
                  postStatus(
                      "/v1/me/language-pair",
                      Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
                      owner.token),
              () ->
                  postStatus(
                      "/v1/me/language-pair",
                      Map.of("sourceLanguage", "de", "targetLanguage", "fr"),
                      owner.token)
            });
    assertThat(statuses).contains(204);
    assertThat(statuses.stream().filter(status -> status == 204).count()).isEqualTo(1);
    assertThat(statuses.stream().filter(status -> status == 409).count()).isEqualTo(1);
    String selected =
        jdbc.queryForObject(
            "select source_language || '->' || target_language from account_language_pairs where owner_id = ?",
            String.class,
            owner.ownerId);
    assertThat(selected).isIn("en->tr", "de->fr");
    Boolean required =
        jdbc.queryForObject(
            "select selection_required from account_language_pairs where owner_id = ?",
            Boolean.class,
            owner.ownerId);
    assertThat(required).isFalse();
    assertThat(wordCount(owner.ownerId)).isEqualTo(2);
  }

  @Test
  void concurrentDeviceRevocationAndWordWriteDoNotLeakAccess() throws Exception {
    Account owner = register();
    List<Integer> statuses =
        race(
            2,
            new ThrowingIntSupplier[] {
              () -> deleteStatus("/v1/me/devices/" + owner.deviceId, owner.token),
              () -> createStatus(owner.token, "abandon", "en", "tr")
            });
    assertThat(statuses.get(0)).isIn(204, 401);
    assertThat(statuses.get(1)).isIn(201, 401);
    Integer words = wordCount(owner.ownerId);
    assertThat(words).isIn(0, 1);
    assertThat(createStatus(owner.token, "later", "en", "tr")).isEqualTo(401);
  }

  private List<Integer> race(int workers, ThrowingIntSupplier action) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    try {
      List<Future<Integer>> futures = new ArrayList<>();
      for (int i = 0; i < workers; i++) {
        futures.add(
            pool.submit(
                () -> {
                  start.await(10, TimeUnit.SECONDS);
                  return action.get();
                }));
      }
      start.countDown();
      List<Integer> statuses = new ArrayList<>();
      for (Future<Integer> future : futures) {
        statuses.add(future.get());
      }
      return statuses;
    } finally {
      pool.shutdownNow();
    }
  }

  private List<Integer> race(int workers, ThrowingIntSupplier[] actions) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    try {
      List<Future<Integer>> futures = new ArrayList<>();
      for (ThrowingIntSupplier action : actions) {
        futures.add(
            pool.submit(
                () -> {
                  start.await(10, TimeUnit.SECONDS);
                  return action.get();
                }));
      }
      start.countDown();
      List<Integer> statuses = new ArrayList<>();
      for (Future<Integer> future : futures) {
        statuses.add(future.get());
      }
      return statuses;
    } finally {
      pool.shutdownNow();
    }
  }

  private int createStatus(String token, String word, String source, String target) {
    return postStatus("/v1/words", simple(word, source, target), token);
  }

  private String createId(String token, String word, String source, String target)
      throws Exception {
    ResponseEntity<String> response =
        rest.exchange(
            url("/v1/words"),
            HttpMethod.POST,
            json(simple(word, source, target), token),
            String.class);
    assertThat(response.getStatusCode().value()).isEqualTo(201);
    return mapper.readTree(response.getBody()).get("id").asText();
  }

  private int postStatus(String path, Object body, String token) {
    return rest.exchange(url(path), HttpMethod.POST, json(body, token), String.class)
        .getStatusCode()
        .value();
  }

  private int putStatus(String path, Object body, String token) {
    return rest.exchange(url(path), HttpMethod.PUT, json(body, token), String.class)
        .getStatusCode()
        .value();
  }

  private int deleteStatus(String path, String token) {
    return rest.exchange(url(path), HttpMethod.DELETE, json(null, token), String.class)
        .getStatusCode()
        .value();
  }

  private static Map<String, Object> simple(String word, String source, String target) {
    return Map.of(
        "word",
        word,
        "sourceLanguage",
        source,
        "targetLanguage",
        target,
        "meanings",
        List.of(Map.of("meaning", "anlam")));
  }

  private Account register() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    ResponseEntity<String> response =
        rest.exchange(
            url("/v1/register"),
            HttpMethod.POST,
            json(DeviceAuthFixtures.register(email, password), null),
            String.class);
    assertThat(response.getStatusCode().value()).isEqualTo(201);
    JsonNode body = mapper.readTree(response.getBody());
    UUID ownerId =
        jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    return new Account(ownerId, body.get("token").asText(), body.get("deviceId").asText());
  }

  private int wordCount(UUID ownerId) {
    return jdbc.queryForObject(
        "select count(*) from words where owner_id = ?", Integer.class, ownerId);
  }

  private int additions(UUID ownerId) {
    return jdbc.queryForObject(
        "select coalesce(sum(addition_count),0) from usage_daily where owner_id = ?",
        Integer.class,
        ownerId);
  }

  private HttpEntity<Object> json(Object body, String token) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    if (token != null) {
      headers.setBearerAuth(token);
    }
    return new HttpEntity<>(body, headers);
  }

  private String url(String path) {
    return "http://127.0.0.1:" + port + path;
  }

  @FunctionalInterface
  private interface ThrowingIntSupplier {
    int get() throws Exception;
  }

  private record Account(UUID ownerId, String token, String deviceId) {}
}
