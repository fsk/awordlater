package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.device.DeviceAuthFixtures;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.model.SubscriptionPlan;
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
import org.springframework.http.HttpStatus;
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
class Phase102CorrectionsIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;

  @Test
  void freeInitialSelectionLocksAndRejectsRepeatedChanges() throws Exception {
    Account owner = register();
    post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CONFLICT);
    post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "de", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.CONFLICT);
    JsonNode listed = get("/v1/words", owner.token, HttpStatus.OK);
    assertThat(listed.get("items")).hasSize(1);
  }

  @Test
  void premiumUpgradeWithoutVocabularyChangeUnlocksThenDowngradeRequiresOneRetention()
      throws Exception {
    Account owner = register();
    post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    Instant lockedAt = lockedAt(owner.id);
    grantPremiumAfter(owner.id, lockedAt.plusMillis(5));
    Thread.sleep(10);
    post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CREATED);
    expirePremium(owner.id);
    JsonNode listed = get("/v1/words", owner.token, HttpStatus.OK);
    assertThat(listed.get("items")).isEmpty();
    post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "de", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.NO_CONTENT);
    JsonNode retained = get("/v1/words", owner.token, HttpStatus.OK);
    assertThat(retained.get("items")).hasSize(1);
    assertThat(retained.get("items").get(0).get("word").asText()).isEqualTo("Haus");
    post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.CONFLICT);
  }

  @Test
  void historicalRevokedLifetimeFutureAndRefundedCoverageDoNotUnlock() throws Exception {
    Account owner = register();
    post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    Instant lockedAt = lockedAt(owner.id);

    UUID revoked =
        SubscriptionPersistenceSupport.insertMonthly(
            jdbc, owner.id, "EXPIRED", "ps-rev-" + owner.id);
    jdbc.update(
        """
        update subscriptions
        set status = 'REVOKED', auto_renew_enabled = false, revoked_at = now()
        where id = ?
        """,
        revoked);
    SubscriptionPersistenceSupport.insertPaidCoverage(
        jdbc,
        owner.id,
        revoked,
        SubscriptionPlan.MONTHLY,
        lockedAt.minusSeconds(86400),
        lockedAt.plusSeconds(86400));
    assertLocked(owner);

    UUID lifetime =
        SubscriptionPersistenceSupport.insertMonthly(
            jdbc, owner.id, "EXPIRED", "ps-life-" + owner.id);
    jdbc.update(
        """
        update subscriptions
        set plan = 'LIFETIME', status = 'REVOKED', expires_at = null,
            auto_renew_enabled = false, revoked_at = now()
        where id = ?
        """,
        lifetime);
    SubscriptionPersistenceSupport.insertPaidCoverage(
        jdbc, owner.id, lifetime, SubscriptionPlan.LIFETIME, lockedAt.minusSeconds(10_000), null);
    assertLocked(owner);

    UUID future =
        SubscriptionPersistenceSupport.insertMonthly(
            jdbc, owner.id, "EXPIRED", "ps-fut-" + owner.id);
    SubscriptionPersistenceSupport.insertPaidCoverage(
        jdbc,
        owner.id,
        future,
        SubscriptionPlan.MONTHLY,
        Instant.now().plusSeconds(86400),
        Instant.now().plusSeconds(86400 * 30));
    assertLocked(owner);

    UUID refunded =
        SubscriptionPersistenceSupport.insertMonthly(
            jdbc, owner.id, "EXPIRED", "ps-ref-" + owner.id);
    SubscriptionPersistenceSupport.insertPaidCoverage(
        jdbc,
        owner.id,
        refunded,
        SubscriptionPlan.MONTHLY,
        lockedAt.plusSeconds(120),
        lockedAt.plusSeconds(86400));
    jdbc.update(
        """
        insert into subscription_transactions(
            id, owner_id, subscription_id, provider, provider_event_id, provider_transaction_id,
            event_fingerprint, event_origin, event_type, status, amount, currency,
            occurred_at, recorded_at, original_transaction_id, purchased_plan,
            provider_subscription_id)
        select gen_random_uuid(), owner_id, subscription_id, provider, 're-' || id, 'rt-' || id,
               event_fingerprint, 'PROVIDER', 'REFUND_FULL', 'APPLIED', amount, currency,
               now(), now(), id, purchased_plan, provider_subscription_id
        from subscription_transactions
        where subscription_id = ? and event_type = 'PURCHASE_SUCCEEDED'
        """,
        refunded);
    assertLocked(owner);
  }

  @Test
  void languageAccessIsIndependentOfTheFirstEndpoint() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    JsonNode english =
        post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CREATED);
    expirePremium(owner.id);

    assertThat(get("/v1/words", owner.token, HttpStatus.OK).get("items")).isEmpty();
    get("/v1/words/" + english.get("id").asText(), owner.token, HttpStatus.NOT_FOUND);
    assertThat(get("/v1/words/recycle-bin", owner.token, HttpStatus.OK).get("items")).isEmpty();
    post("/v1/words", pair("later", "en", "tr"), owner.token, HttpStatus.CONFLICT);
    JsonNode status = get("/v1/me/language-pair", owner.token, HttpStatus.OK);
    assertThat(status.get("selectionRequired").asBoolean()).isTrue();
  }

  @Test
  void meaningOnlyEditAdvancesAggregateVersionAndUpdatedAt() throws Exception {
    Account owner = register();
    JsonNode created =
        post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    UUID wordId = UUID.fromString(created.get("id").asText());
    Long beforeVersion =
        jdbc.queryForObject("select version from words where id = ?", Long.class, wordId);
    Instant beforeUpdated =
        jdbc.queryForObject("select updated_at from words where id = ?", Instant.class, wordId);
    String senseId = created.get("meanings").get(0).get("id").asText();
    put(
        "/v1/words/" + wordId,
        Map.of(
            "word",
            "abandon",
            "sourceLanguage",
            "en",
            "targetLanguage",
            "tr",
            "meanings",
            List.of(Map.of("id", senseId, "meaning", "bırakmak"))),
        owner.token,
        HttpStatus.OK);
    Long afterVersion =
        jdbc.queryForObject("select version from words where id = ?", Long.class, wordId);
    Instant afterUpdated =
        jdbc.queryForObject("select updated_at from words where id = ?", Instant.class, wordId);
    Long revision =
        jdbc.queryForObject("select content_revision from words where id = ?", Long.class, wordId);
    assertThat(afterVersion).isGreaterThan(beforeVersion);
    assertThat(afterUpdated).isAfterOrEqualTo(beforeUpdated);
    assertThat(revision).isEqualTo(1L);
  }

  @Test
  void concurrentRetentionAllowsOnlyOneSelection() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CREATED);
    expirePremium(owner.id);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      Future<Integer> first =
          pool.submit(
              () -> {
                start.await(5, TimeUnit.SECONDS);
                return status(
                    "/v1/me/language-pair",
                    Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
                    owner.token);
              });
      Future<Integer> second =
          pool.submit(
              () -> {
                start.await(5, TimeUnit.SECONDS);
                return status(
                    "/v1/me/language-pair",
                    Map.of("sourceLanguage", "de", "targetLanguage", "tr"),
                    owner.token);
              });
      start.countDown();
      List<Integer> results =
          List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
      assertThat(results).contains(204);
      assertThat(results.stream().filter(code -> code == 204).count()).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  private void assertLocked(Account owner) throws Exception {
    post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CONFLICT);
    JsonNode listed = get("/v1/words", owner.token, HttpStatus.OK);
    assertThat(listed.get("items")).hasSize(1);
  }

  private void grantPremiumAfter(UUID ownerId, Instant start) {
    MembershipFixtures.grantMonthlyPremium(jdbc, ownerId);
    jdbc.update(
        """
        update subscription_transactions
        set coverage_start_at = ?, occurred_at = ?, recorded_at = ?
        where owner_id = ?
        """,
        java.sql.Timestamp.from(start),
        java.sql.Timestamp.from(start),
        java.sql.Timestamp.from(start),
        ownerId);
  }

  private Instant lockedAt(UUID ownerId) {
    return jdbc.queryForObject(
        "select locked_at from account_language_pairs where owner_id = ?", Instant.class, ownerId);
  }

  private void expirePremium(UUID ownerId) {
    jdbc.update(
        """
        update subscriptions
        set status = 'EXPIRED', auto_renew_enabled = false
        where owner_id = ?
        """,
        ownerId);
    jdbc.update(
        """
        update subscription_transactions
        set coverage_end_at = coverage_start_at + interval '1 millisecond'
        where owner_id = ? and coverage_start_at is not null
        """,
        ownerId);
  }

  private Account register() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    JsonNode body =
        post(
            "/v1/register", DeviceAuthFixtures.register(email, password), null, HttpStatus.CREATED);
    UUID id = jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    return new Account(id, body.get("token").asText());
  }

  private static Map<String, Object> pair(String word, String source, String target) {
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

  private JsonNode get(String path, String token, HttpStatus expected) throws Exception {
    return read(exchange(path, HttpMethod.GET, null, token, expected));
  }

  private JsonNode post(String path, Object body, String token, HttpStatus expected)
      throws Exception {
    return read(exchange(path, HttpMethod.POST, body, token, expected));
  }

  private JsonNode post(String path, Object body, HttpStatus expected) throws Exception {
    return post(path, body, null, expected);
  }

  private JsonNode put(String path, Object body, String token, HttpStatus expected)
      throws Exception {
    return read(exchange(path, HttpMethod.PUT, body, token, expected));
  }

  private int status(String path, Object body, String token) {
    return exchange(path, HttpMethod.POST, body, token, null).getStatusCode().value();
  }

  private JsonNode read(ResponseEntity<String> response) throws Exception {
    String body = response.getBody();
    return body == null || body.isBlank() ? mapper.nullNode() : mapper.readTree(body);
  }

  private ResponseEntity<String> exchange(
      String path, HttpMethod method, Object body, String token, HttpStatus expected) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    if (token != null) {
      headers.setBearerAuth(token);
    }
    ResponseEntity<String> response =
        rest.exchange(
            "http://127.0.0.1:" + port + path,
            method,
            new HttpEntity<>(body, headers),
            String.class);
    if (expected != null) {
      assertThat(response.getStatusCode()).isEqualTo(expected);
    }
    return response;
  }

  private record Account(UUID id, String token) {}
}
