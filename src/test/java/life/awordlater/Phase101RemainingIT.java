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
import java.util.concurrent.locks.LockSupport;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.device.DeviceAuthFixtures;
import life.awordlater.usage.MembershipFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@ActiveProfiles("test")
@Import(MutableClockConfiguration.class)
@TestPropertySource(
    properties = {"awordlater.payment.mock.enabled=true", "awordlater.recycle.enabled=false"})
class Phase101RemainingIT {

  private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired MutableClockConfiguration.MutableClock clock;
  @Autowired TransactionTemplate transactions;
  @Autowired AccountLockService accountLocks;

  @BeforeEach
  void resetClock() {
    clock.setInstant(NOW);
  }

  @Test
  void inactiveDeviceReactivatesWhenCapacityRemains() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    exchange("/v1/logout", HttpMethod.POST, null, owner.token, HttpStatus.NO_CONTENT);
    JsonNode again =
        post(
            "/v1/login",
            DeviceAuthFixtures.login(
                owner.email, owner.password, owner.installationId, owner.credential),
            null,
            HttpStatus.OK);
    assertThat(again.get("deviceId").asText()).isEqualTo(owner.deviceId);
    assertThat(activeSlots(owner.id)).isEqualTo(1);
  }

  @Test
  void inactiveDeviceCannotReactivateAfterSessionExpiryWhenSlotIsTaken() throws Exception {
    Account owner = register();
    jdbc.update(
        "update sessions set expires_at = ? where owner_id = ?",
        java.sql.Timestamp.from(NOW.minusSeconds(1)),
        owner.id);
    String installationB = UUID.randomUUID().toString();
    post(
        "/v1/login",
        DeviceAuthFixtures.login(owner.email, owner.password, installationB, null),
        null,
        HttpStatus.OK);
    JsonNode blocked =
        post(
            "/v1/login",
            DeviceAuthFixtures.login(
                owner.email, owner.password, owner.installationId, owner.credential),
            null,
            HttpStatus.CONFLICT);
    assertThat(blocked.get("code").asText()).isEqualTo("DEVICE_LIMIT_REACHED");
    assertThat(activeSlots(owner.id)).isEqualTo(1);
  }

  @Test
  void inactivePremiumDeviceCannotBypassThreeActiveSlots() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    JsonNode second = loginNew(owner);
    loginNew(owner);
    exchange(
        "/v1/logout", HttpMethod.POST, null, second.get("token").asText(), HttpStatus.NO_CONTENT);
    loginNew(owner);
    assertThat(activeSlots(owner.id)).isEqualTo(3);
    JsonNode blocked =
        post(
            "/v1/login",
            DeviceAuthFixtures.login(
                owner.email,
                owner.password,
                second.get("installationId").asText(),
                second.get("deviceCredential").asText()),
            null,
            HttpStatus.CONFLICT);
    assertThat(blocked.get("code").asText()).isEqualTo("DEVICE_LIMIT_REACHED");
    assertThat(activeSlots(owner.id)).isEqualTo(3);
  }

  @Test
  void inactiveInstallationCanReplaceAnotherActiveDevice() throws Exception {
    Account owner = register();
    exchange("/v1/logout", HttpMethod.POST, null, owner.token, HttpStatus.NO_CONTENT);
    JsonNode other = loginNew(owner);
    JsonNode blocked =
        post(
            "/v1/login",
            DeviceAuthFixtures.login(
                owner.email, owner.password, owner.installationId, owner.credential),
            null,
            HttpStatus.CONFLICT);
    JsonNode replaced =
        post(
            "/v1/login/replace",
            Map.of(
                "selectionToken",
                blocked.get("selectionToken").asText(),
                "deviceId",
                other.get("deviceId").asText()),
            null,
            HttpStatus.OK);
    assertThat(replaced.get("deviceId").asText()).isEqualTo(owner.deviceId);
    assertThat(activeSlots(owner.id)).isEqualTo(1);
    Integer devices =
        jdbc.queryForObject(
            "select count(*) from devices where owner_id = ? and revoked_at is null",
            Integer.class,
            owner.id);
    assertThat(devices).isEqualTo(1);
  }

  @Test
  void revokedDeviceCannotReloginWithOldCredentials() throws Exception {
    Account owner = register();
    exchange(
        "/v1/me/devices/" + owner.deviceId,
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NO_CONTENT);
    JsonNode again =
        post(
            "/v1/login",
            DeviceAuthFixtures.login(
                owner.email, owner.password, owner.installationId, owner.credential),
            null,
            HttpStatus.OK);
    assertThat(again.get("deviceId").asText()).isNotEqualTo(owner.deviceId);
    Integer revoked =
        jdbc.queryForObject(
            "select count(*) from devices where id = ? and revoked_at is not null",
            Integer.class,
            UUID.fromString(owner.deviceId));
    assertThat(revoked).isEqualTo(1);
  }

  @Test
  void concurrentInactiveReactivationsKeepOneFreeSlot() throws Exception {
    Account owner = register();
    exchange("/v1/logout", HttpMethod.POST, null, owner.token, HttpStatus.NO_CONTENT);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<Integer> first =
          pool.submit(
              () -> {
                start.await(5, TimeUnit.SECONDS);
                return status(
                    "/v1/login",
                    DeviceAuthFixtures.login(
                        owner.email, owner.password, owner.installationId, owner.credential));
              });
      Future<Integer> second =
          pool.submit(
              () -> {
                start.await(5, TimeUnit.SECONDS);
                return status(
                    "/v1/login",
                    DeviceAuthFixtures.login(
                        owner.email, owner.password, UUID.randomUUID().toString(), null));
              });
      start.countDown();
      List<Integer> statuses = List.of(first.get(), second.get());
      assertThat(statuses).containsExactlyInAnyOrder(200, 409);
      assertThat(activeSlots(owner.id)).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void lockedVocabularyStaysHiddenFromRecycleBinRestoreAndPlans() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    JsonNode english =
        post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    JsonNode german = post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CREATED);
    exchange(
        "/v1/words/" + german.get("id").asText(),
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NO_CONTENT);
    expirePremium(owner.id);
    post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.NO_CONTENT);
    JsonNode bin = get("/v1/words/recycle-bin", owner.token, HttpStatus.OK);
    assertThat(bin.get("items")).isEmpty();
    post(
        "/v1/words/" + german.get("id").asText() + "/restore",
        Map.of(),
        owner.token,
        HttpStatus.CONFLICT);
    exchange(
        "/v1/words/" + german.get("id").asText() + "/permanent",
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.CONFLICT);
    Integer remainingLocked =
        jdbc.queryForObject(
            "select count(*) from words where id = ?",
            Integer.class,
            UUID.fromString(german.get("id").asText()));
    assertThat(remainingLocked).isEqualTo(1);
    JsonNode duplicate =
        post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CONFLICT);
    assertThat(duplicate.has("meanings")).isFalse();
    JsonNode events =
        mapper.readTree(
            exchange(
                    "/v1/plans/" + UUID.randomUUID(),
                    HttpMethod.PUT,
                    Map.of("start", NOW.plusSeconds(120).toString(), "minutes", 10, "count", 1),
                    owner.token,
                    HttpStatus.OK)
                .getBody());
    assertThat(events.get(0).get("wordId").asText()).isEqualTo(english.get("id").asText());
    restorePremium(owner.id);
    get("/v1/words/" + english.get("id").asText(), owner.token, HttpStatus.OK);
    JsonNode restoredBin = get("/v1/words/recycle-bin", owner.token, HttpStatus.OK);
    assertThat(restoredBin.get("items")).hasSize(1);
  }

  @Test
  void restoringRecycledVocabularyCannotChangeTheFreePair() throws Exception {
    Account owner = register();
    JsonNode created =
        post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    exchange(
        "/v1/words/" + created.get("id").asText(),
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NO_CONTENT);
    post(
        "/v1/words/" + created.get("id").asText() + "/restore",
        Map.of(),
        owner.token,
        HttpStatus.OK);
    post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CONFLICT);
  }

  @Test
  void upgradeWithoutVocabularyMutationReopensRetentionAfterDowngrade() throws Exception {
    Account owner = register();
    post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    get("/v1/me/language-pair", owner.token, HttpStatus.OK);
    post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CREATED);
    expirePremium(owner.id);
    JsonNode status = get("/v1/me/language-pair", owner.token, HttpStatus.OK);
    assertThat(status.get("selectionRequired").asBoolean()).isTrue();
    post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "de", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.NO_CONTENT);
    post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.CONFLICT);
    restorePremium(owner.id);
    get("/v1/me/language-pair", owner.token, HttpStatus.OK);
    expirePremium(owner.id);
    post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.NO_CONTENT);
    JsonNode listed = get("/v1/words", owner.token, HttpStatus.OK);
    assertThat(listed.get("items")).hasSize(1);
  }

  @Test
  void recycleRetentionUsesTheInjectedClockIndependentlyOfTheScheduler() throws Exception {
    Account owner = register();
    JsonNode created =
        post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    exchange(
        "/v1/words/" + created.get("id").asText(),
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NO_CONTENT);
    clock.setInstant(NOW.plusSeconds(30L * 24 * 60 * 60).minusNanos(1000));
    post(
        "/v1/words/" + created.get("id").asText() + "/restore",
        Map.of(),
        owner.token,
        HttpStatus.OK);
    exchange(
        "/v1/words/" + created.get("id").asText(),
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NO_CONTENT);
    clock.setInstant(NOW.plusSeconds(60L * 24 * 60 * 60));
    JsonNode relogin =
        post(
            "/v1/login",
            DeviceAuthFixtures.login(
                owner.email, owner.password, owner.installationId, owner.credential),
            null,
            HttpStatus.OK);
    String token = relogin.get("token").asText();
    JsonNode bin = get("/v1/words/recycle-bin", token, HttpStatus.OK);
    assertThat(bin.get("items")).isEmpty();
    post(
        "/v1/words/" + created.get("id").asText() + "/restore",
        Map.of(),
        token,
        HttpStatus.NOT_FOUND);
  }

  @Test
  void senseUpdatesPreserveSwapAndRejectDuplicateIds() throws Exception {
    Account owner = register();
    JsonNode created =
        post(
            "/v1/words",
            Map.of(
                "word",
                "abandon",
                "sourceLanguage",
                "en",
                "targetLanguage",
                "tr",
                "meanings",
                List.of(
                    Map.of(
                        "meaning",
                        "terk etmek",
                        "sourceSynonyms",
                        List.of("leave"),
                        "examples",
                        List.of(Map.of("sentence", "They left.", "translation", "Gittiler."))),
                    Map.of("meaning", "vazgeçmek"))),
            owner.token,
            HttpStatus.CREATED);
    String first = created.get("meanings").get(0).get("id").asText();
    String second = created.get("meanings").get(1).get("id").asText();
    JsonNode swapped =
        put(
            "/v1/words/" + created.get("id").asText(),
            Map.of(
                "word",
                "abandon",
                "sourceLanguage",
                "en",
                "targetLanguage",
                "tr",
                "meanings",
                List.of(
                    Map.of("id", second, "meaning", "vazgeçmek"),
                    Map.of(
                        "id",
                        first,
                        "meaning",
                        "terk etmek",
                        "sourceSynonyms",
                        List.of("leave"),
                        "examples",
                        List.of(Map.of("sentence", "They left.", "translation", "Gittiler."))))),
            owner.token,
            HttpStatus.OK);
    assertThat(swapped.get("meanings").get(0).get("id").asText()).isEqualTo(second);
    assertThat(swapped.get("meanings").get(1).get("id").asText()).isEqualTo(first);
    put(
        "/v1/words/" + created.get("id").asText(),
        Map.of(
            "word",
            "abandon",
            "sourceLanguage",
            "en",
            "targetLanguage",
            "tr",
            "meanings",
            List.of(
                Map.of("id", first, "meaning", "terk etmek"),
                Map.of("id", first, "meaning", "vazgeçmek"))),
        owner.token,
        HttpStatus.BAD_REQUEST);
    JsonNode unchanged = get("/v1/words/" + created.get("id").asText(), owner.token, HttpStatus.OK);
    assertThat(unchanged.get("meanings").get(0).get("id").asText()).isEqualTo(second);
  }

  @Test
  void selectionTokenExpiringWhileWaitingForTheAccountLockIsRejected() throws Exception {
    Account owner = register();
    JsonNode blocked =
        post(
            "/v1/login",
            DeviceAuthFixtures.login(
                owner.email, owner.password, UUID.randomUUID().toString(), null),
            null,
            HttpStatus.CONFLICT);
    String selection = blocked.get("selectionToken").asText();
    CountDownLatch locked = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<?> holder =
          pool.submit(
              () ->
                  transactions.executeWithoutResult(
                      status -> {
                        accountLocks.lockRequired(owner.id);
                        locked.countDown();
                        await(release);
                      }));
      assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
      Future<Integer> replace =
          pool.submit(
              () ->
                  status(
                      "/v1/login/replace",
                      Map.of("selectionToken", selection, "deviceId", owner.deviceId)));
      awaitLockWaiter();
      clock.setInstant(NOW.plusSeconds(11 * 60));
      release.countDown();
      holder.get(5, TimeUnit.SECONDS);
      assertThat(replace.get(10, TimeUnit.SECONDS)).isEqualTo(401);
      assertThat(activeSlots(owner.id)).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  private void awaitLockWaiter() {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      Integer waiters =
          jdbc.queryForObject(
              "select count(*) from pg_stat_activity where wait_event_type = 'Lock'",
              Integer.class);
      if (waiters != null && waiters > 0) {
        return;
      }
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
    }
    throw new IllegalStateException("replacement did not wait for the account lock");
  }

  private JsonNode loginNew(Account owner) throws Exception {
    String installationId = UUID.randomUUID().toString();
    JsonNode body =
        post(
            "/v1/login",
            DeviceAuthFixtures.login(owner.email, owner.password, installationId, null),
            null,
            HttpStatus.OK);
    ((com.fasterxml.jackson.databind.node.ObjectNode) body).put("installationId", installationId);
    return body;
  }

  private int activeSlots(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(distinct d.id) from devices d
            join sessions s on s.device_id = d.id
            where d.owner_id = ?
              and d.revoked_at is null
              and s.expires_at > ?
            """,
            Integer.class,
            ownerId,
            java.sql.Timestamp.from(clock.instant()));
    return count == null ? 0 : count;
  }

  private void restorePremium(UUID ownerId) {
    jdbc.update(
        """
        update subscriptions
        set status = 'ACTIVE', auto_renew_enabled = true, expires_at = ?
        where owner_id = ?
        """,
        java.sql.Timestamp.from(Instant.parse("2030-01-01T00:00:00Z")),
        ownerId);
    jdbc.update(
        "update subscription_transactions set coverage_end_at = ? where owner_id = ?",
        java.sql.Timestamp.from(Instant.parse("2030-01-01T00:00:00Z")),
        ownerId);
  }

  private void expirePremium(UUID ownerId) {
    jdbc.update(
        "update subscriptions set status = 'EXPIRED', auto_renew_enabled = false, expires_at = ? where owner_id = ?",
        java.sql.Timestamp.from(clock.instant().minusSeconds(86400)),
        ownerId);
    jdbc.update(
        "update subscription_transactions set coverage_end_at = ? where owner_id = ?",
        java.sql.Timestamp.from(clock.instant().minusSeconds(86400)),
        ownerId);
  }

  private Account register() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    String installationId = UUID.randomUUID().toString();
    JsonNode body =
        post(
            "/v1/register",
            DeviceAuthFixtures.register(email, password, "UTC", installationId),
            null,
            HttpStatus.CREATED);
    UUID id = jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    return new Account(
        id,
        email,
        password,
        installationId,
        body.get("deviceId").asText(),
        body.get("deviceCredential").asText(),
        body.get("token").asText());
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

  private JsonNode put(String path, Object body, String token, HttpStatus expected)
      throws Exception {
    return read(exchange(path, HttpMethod.PUT, body, token, expected));
  }

  private int status(String path, Object body) {
    return exchange(path, HttpMethod.POST, body, null, null).getStatusCode().value();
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

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("lock holder timed out");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(exception);
    }
  }

  private record Account(
      UUID id,
      String email,
      String password,
      String installationId,
      String deviceId,
      String credential,
      String token) {}
}
