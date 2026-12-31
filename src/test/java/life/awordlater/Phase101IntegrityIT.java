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
import life.awordlater.usage.MembershipFixtures;
import life.awordlater.word.VocabularyFixtures;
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
@TestPropertySource(
    properties = {"awordlater.payment.mock.enabled=true", "awordlater.recycle.enabled=false"})
class Phase101IntegrityIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;

  @Test
  void modernVocabularyRejectsLegacyPayloadsAndRemovedV2Routes() throws Exception {
    Account owner = register();
    assertUnavailable("/v2/words", HttpMethod.GET, null, owner.token);
    assertUnavailable(
        "/v2/register",
        HttpMethod.POST,
        DeviceAuthFixtures.register("a@example.org", "password1"),
        null);
    post(
        "/v1/words",
        Map.of("word", "abandon", "meanings", List.of("anlam")),
        owner.token,
        HttpStatus.BAD_REQUEST);
    post(
        "/v1/words",
        Map.of(
            "word",
            "abandon",
            "targetLanguage",
            "tr",
            "meanings",
            List.of(Map.of("meaning", "anlam"))),
        owner.token,
        HttpStatus.BAD_REQUEST);
    post(
        "/v1/words",
        Map.of(
            "word",
            "abandon",
            "sourceLanguage",
            "en",
            "meanings",
            List.of(Map.of("meaning", "anlam"))),
        owner.token,
        HttpStatus.BAD_REQUEST);
    post(
        "/v1/words",
        Map.of(
            "word", "abandon",
            "sourceLanguage", "en",
            "targetLanguage", "tr",
            "meanings", List.of()),
        owner.token,
        HttpStatus.BAD_REQUEST);
    JsonNode created =
        post(
            "/v1/words",
            VocabularyFixtures.payload("abandon", "terk etmek"),
            owner.token,
            HttpStatus.CREATED);
    assertThat(created.get("sourceLanguage").asText()).isEqualTo("en");
    JsonNode duplicate =
        post(
            "/v1/words",
            VocabularyFixtures.payload("Abandon", "terk etmek"),
            owner.token,
            HttpStatus.CONFLICT);
    assertThat(duplicate.get("code").asText()).isEqualTo("WORD_ALREADY_EXISTS");
    post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CONFLICT);
    Integer additions =
        jdbc.queryForObject(
            "select coalesce(sum(addition_count),0) from usage_daily where owner_id = ?",
            Integer.class,
            owner.id);
    assertThat(additions).isEqualTo(1);
  }

  @Test
  void premiumMayCreateMultiplePairsAndDowngradeLocksTheRest() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    JsonNode english =
        post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    JsonNode german = post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CREATED);
    expirePremium(owner.id);
    JsonNode listed = get("/v1/words", owner.token, HttpStatus.OK);
    assertThat(listed.get("items")).isEmpty();
    get("/v1/words/" + english.get("id").asText(), owner.token, HttpStatus.NOT_FOUND);
    post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.NO_CONTENT);
    listed = get("/v1/words", owner.token, HttpStatus.OK);
    assertThat(listed.get("items")).hasSize(1);
    get("/v1/words/" + german.get("id").asText(), owner.token, HttpStatus.NOT_FOUND);
    exchange(
        "/v1/words/" + german.get("id").asText(),
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NOT_FOUND);
    post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "de", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.CONFLICT);
    post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.NO_CONTENT);
  }

  @Test
  void freePairStaysLockedAfterDeletingAllWords() throws Exception {
    Account owner = register();
    JsonNode created =
        post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    exchange(
        "/v1/words/" + created.get("id").asText(),
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NO_CONTENT);
    post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CONFLICT);
    exchange(
        "/v1/words/" + created.get("id").asText() + "/permanent",
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NO_CONTENT);
    post("/v1/words", pair("Haus", "de", "tr"), owner.token, HttpStatus.CONFLICT);
    post("/v1/words", pair("leave", "en", "tr"), owner.token, HttpStatus.CREATED);
  }

  @Test
  void recycledDuplicateReturnsRestoreInformationAndSenseIdsStayStable() throws Exception {
    Account owner = register();
    JsonNode created =
        post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    String senseId = created.get("meanings").get(0).get("id").asText();
    exchange(
        "/v1/words/" + created.get("id").asText(),
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NO_CONTENT);
    JsonNode recycled =
        post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CONFLICT);
    assertThat(recycled.get("code").asText()).isEqualTo("WORD_IN_RECYCLE_BIN");
    assertThat(recycled.get("deleted").asBoolean()).isTrue();
    JsonNode restored =
        post(
            "/v1/words/" + created.get("id").asText() + "/restore",
            Map.of(),
            owner.token,
            HttpStatus.OK);
    assertThat(restored.get("meanings").get(0).get("id").asText()).isEqualTo(senseId);
    JsonNode updated =
        exchange(
                        "/v1/words/" + created.get("id").asText(),
                        HttpMethod.PUT,
                        Map.of(
                            "word",
                            "abandon",
                            "sourceLanguage",
                            "en",
                            "targetLanguage",
                            "tr",
                            "meanings",
                            List.of(
                                Map.of("id", senseId, "meaning", "bırakmak"),
                                Map.of("meaning", "vazgeçmek"))),
                        owner.token,
                        HttpStatus.OK)
                    .getBody()
                == null
            ? mapper.nullNode()
            : mapper.readTree(
                exchange(
                        "/v1/words/" + created.get("id").asText(),
                        HttpMethod.PUT,
                        Map.of(
                            "word",
                            "abandon",
                            "sourceLanguage",
                            "en",
                            "targetLanguage",
                            "tr",
                            "meanings",
                            List.of(
                                Map.of("id", senseId, "meaning", "bırakmak"),
                                Map.of("meaning", "vazgeçmek"))),
                        owner.token,
                        HttpStatus.OK)
                    .getBody());
    assertThat(updated.get("meanings").get(0).get("id").asText()).isEqualTo(senseId);
    exchange(
        "/v1/words/" + created.get("id").asText(),
        HttpMethod.PUT,
        Map.of(
            "word",
            "abandon",
            "sourceLanguage",
            "en",
            "targetLanguage",
            "tr",
            "meanings",
            List.of(Map.of("id", UUID.randomUUID().toString(), "meaning", "x"))),
        owner.token,
        HttpStatus.NOT_FOUND);
  }

  @Test
  void expiredRecycleCannotRestoreAndDoesNotBlockReadd() throws Exception {
    Account owner = register();
    JsonNode created =
        post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    exchange(
        "/v1/words/" + created.get("id").asText(),
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NO_CONTENT);
    jdbc.update(
        "update words set deleted_at = ? where id = ?",
        java.sql.Timestamp.from(Instant.now().minusSeconds(30L * 24 * 60 * 60)),
        UUID.fromString(created.get("id").asText()));
    JsonNode bin = get("/v1/words/recycle-bin", owner.token, HttpStatus.OK);
    assertThat(bin.get("items")).isEmpty();
    post(
        "/v1/words/" + created.get("id").asText() + "/restore",
        Map.of(),
        owner.token,
        HttpStatus.NOT_FOUND);
    JsonNode readded =
        post("/v1/words", pair("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    assertThat(readded.get("id").asText()).isNotEqualTo(created.get("id").asText());
  }

  @Test
  void inactiveRegisteredDeviceCannotBypassFreeSlotLimit() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    String installationA = UUID.randomUUID().toString();
    JsonNode registered =
        post(
            "/v1/register",
            DeviceAuthFixtures.register(email, password, "UTC", installationA),
            null,
            HttpStatus.CREATED);
    exchange(
        "/v1/logout",
        HttpMethod.POST,
        null,
        registered.get("token").asText(),
        HttpStatus.NO_CONTENT);
    String installationB = UUID.randomUUID().toString();
    JsonNode deviceB =
        post(
            "/v1/login",
            DeviceAuthFixtures.login(email, password, installationB, null),
            null,
            HttpStatus.OK);
    JsonNode blocked =
        post(
            "/v1/login",
            DeviceAuthFixtures.login(
                email, password, installationA, registered.get("deviceCredential").asText()),
            null,
            HttpStatus.CONFLICT);
    assertThat(blocked.get("code").asText()).isEqualTo("DEVICE_LIMIT_REACHED");
    Integer active =
        jdbc.queryForObject(
            """
            select count(*) from devices d
            join sessions s on s.device_id = d.id
            where d.owner_id = (select id from accounts where email = ?)
              and d.revoked_at is null
              and s.expires_at > now()
            """,
            Integer.class,
            email);
    assertThat(active).isEqualTo(1);
    assertThat(deviceB.get("token").asText()).isNotBlank();
  }

  @Test
  void concurrentRetentionOfDifferentPairsKeepsOneSelection() throws Exception {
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
                return exchange(
                        "/v1/me/language-pair",
                        HttpMethod.POST,
                        Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
                        owner.token,
                        null)
                    .getStatusCode()
                    .value();
              });
      Future<Integer> second =
          pool.submit(
              () -> {
                start.await(5, TimeUnit.SECONDS);
                return exchange(
                        "/v1/me/language-pair",
                        HttpMethod.POST,
                        Map.of("sourceLanguage", "de", "targetLanguage", "tr"),
                        owner.token,
                        null)
                    .getStatusCode()
                    .value();
              });
      start.countDown();
      List<Integer> statuses =
          List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
      assertThat(statuses).contains(204);
      assertThat(statuses.stream().filter(status -> status == 204).count()).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  private void expirePremium(UUID ownerId) {
    jdbc.update(
        "update subscriptions set status = 'EXPIRED', auto_renew_enabled = false, expires_at = now() - interval '1 day' where owner_id = ?",
        ownerId);
    jdbc.update(
        "update subscription_transactions set coverage_end_at = now() - interval '1 day' where owner_id = ?",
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

  private JsonNode get(String path, String token, HttpStatus status) throws Exception {
    return read(exchange(path, HttpMethod.GET, null, token, status));
  }

  private JsonNode post(String path, Object body, String token, HttpStatus status)
      throws Exception {
    return read(exchange(path, HttpMethod.POST, body, token, status));
  }

  private JsonNode read(ResponseEntity<String> response) throws Exception {
    String body = response.getBody();
    return body == null || body.isBlank() ? mapper.nullNode() : mapper.readTree(body);
  }

  private void assertUnavailable(String path, HttpMethod method, Object body, String token) {
    int status = exchange(path, method, body, token, null).getStatusCode().value();
    assertThat(status).isIn(401, 403, 404, 405);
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
