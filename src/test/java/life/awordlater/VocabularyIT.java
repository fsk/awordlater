package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
class VocabularyIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;

  @Test
  void createsStructuredWordSelectsFreePairAndRejectsOtherPairs() throws Exception {
    Account owner = register();
    JsonNode created = post("/v1/words", abandon("en", "tr"), owner.token, HttpStatus.CREATED);
    assertThat(created.get("word").asText()).isEqualTo("abandon");
    assertThat(created.get("sourceLanguage").asText()).isEqualTo("en");
    assertThat(created.get("meanings")).hasSize(2);
    assertThat(created.get("meanings").get(0).get("sourceSynonyms").get(0).asText())
        .isEqualTo("leave");
    assertThat(created.get("meanings").get(0).get("examples").get(0).get("translation").asText())
        .isEqualTo("Binayı terk ettiler.");

    JsonNode pair = get("/v1/me/language-pair", owner.token, HttpStatus.OK);
    assertThat(pair.get("sourceLanguage").asText()).isEqualTo("en");
    assertThat(pair.get("targetLanguage").asText()).isEqualTo("tr");
    assertThat(pair.get("selectionRequired").asBoolean()).isFalse();

    post("/v1/words", simple("Haus", "de", "tr"), owner.token, HttpStatus.CONFLICT);
    JsonNode listed = get("/v1/words", owner.token, HttpStatus.OK);
    assertThat(listed.get("items")).hasSize(1);
  }

  @Test
  void duplicateNormalizedWordReturnsConflictWithoutChargingQuota() throws Exception {
    Account owner = register();
    JsonNode created =
        post("/v1/words", simple("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    JsonNode duplicate =
        post("/v1/words", simple("Abandon", "en", "tr"), owner.token, HttpStatus.CONFLICT);
    assertThat(duplicate.get("code").asText()).isEqualTo("WORD_ALREADY_EXISTS");
    assertThat(duplicate.get("wordId").asText()).isEqualTo(created.get("id").asText());
    assertThat(duplicate.get("deleted").asBoolean()).isFalse();
    Integer additions =
        jdbc.queryForObject(
            "select coalesce(sum(addition_count),0) from usage_daily where owner_id = ?",
            Integer.class,
            owner.ownerId);
    assertThat(additions).isEqualTo(1);
  }

  @Test
  void recycleRestoreAndPermanentDeletionPreserveQuotaAndIdentity() throws Exception {
    Account owner = register();
    JsonNode created =
        post("/v1/words", simple("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    String wordId = created.get("id").asText();
    exchange("/v1/words/" + wordId, HttpMethod.DELETE, null, owner.token, HttpStatus.NO_CONTENT);
    assertThat(get("/v1/words", owner.token, HttpStatus.OK).get("items")).isEmpty();
    JsonNode recycled = get("/v1/words/recycle-bin", owner.token, HttpStatus.OK);
    assertThat(recycled.get("items")).hasSize(1);
    assertThat(recycled.get("items").get(0).get("id").asText()).isEqualTo(wordId);

    JsonNode duplicate =
        post("/v1/words", simple("abandon", "en", "tr"), owner.token, HttpStatus.CONFLICT);
    assertThat(duplicate.get("code").asText()).isEqualTo("WORD_IN_RECYCLE_BIN");
    assertThat(duplicate.get("deleted").asBoolean()).isTrue();

    JsonNode restored =
        post("/v1/words/" + wordId + "/restore", Map.of(), owner.token, HttpStatus.OK);
    assertThat(restored.get("id").asText()).isEqualTo(wordId);
    Integer additions =
        jdbc.queryForObject(
            "select coalesce(sum(addition_count),0) from usage_daily where owner_id = ?",
            Integer.class,
            owner.ownerId);
    assertThat(additions).isEqualTo(1);

    exchange("/v1/words/" + wordId, HttpMethod.DELETE, null, owner.token, HttpStatus.NO_CONTENT);
    exchange(
        "/v1/words/" + wordId + "/permanent",
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NO_CONTENT);
    Integer remaining =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ?", Integer.class, owner.ownerId);
    assertThat(remaining).isZero();
    JsonNode pair = get("/v1/me/language-pair", owner.token, HttpStatus.OK);
    assertThat(pair.get("sourceLanguage").asText()).isEqualTo("en");
  }

  @Test
  void premiumMayUseMultiplePairsAndDowngradeRequiresSelection() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.ownerId);
    post("/v1/words", simple("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    post("/v1/words", simple("Haus", "de", "fr"), owner.token, HttpStatus.CREATED);
    assertThat(get("/v1/words", owner.token, HttpStatus.OK).get("items")).hasSize(2);

    jdbc.update(
        """
        update subscriptions
        set status = 'EXPIRED', auto_renew_enabled = false, expires_at = now() - interval '1 day'
        where owner_id = ?
        """,
        owner.ownerId);
    jdbc.update(
        "update subscription_transactions set coverage_end_at = now() - interval '1 day' where owner_id = ?",
        owner.ownerId);
    JsonNode pair = get("/v1/me/language-pair", owner.token, HttpStatus.OK);
    assertThat(pair.get("selectionRequired").asBoolean()).isTrue();
    post("/v1/words", simple("later", "en", "tr"), owner.token, HttpStatus.CONFLICT);
    post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.NO_CONTENT);
    JsonNode listed = get("/v1/words", owner.token, HttpStatus.OK);
    assertThat(listed.get("items")).hasSize(1);
    assertThat(listed.get("items").get(0).get("word").asText()).isEqualTo("abandon");
    Integer stored =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ?", Integer.class, owner.ownerId);
    assertThat(stored).isEqualTo(2);
  }

  @Test
  void ownershipIsolationAndValidation() throws Exception {
    Account owner = register();
    Account other = register();
    JsonNode created =
        post("/v1/words", simple("abandon", "en", "tr"), owner.token, HttpStatus.CREATED);
    String path = "/v1/words/" + created.get("id").asText();
    exchange(path, HttpMethod.GET, null, other.token, HttpStatus.NOT_FOUND);
    exchange(path, HttpMethod.DELETE, null, other.token, HttpStatus.NOT_FOUND);
    post("/v1/words", simple("abandon", "not a tag", "tr"), owner.token, HttpStatus.BAD_REQUEST);
    post(
        "/v1/words",
        Map.of(
            "word", "abandon",
            "sourceLanguage", "en",
            "targetLanguage", "tr",
            "meanings", List.of()),
        owner.token,
        HttpStatus.BAD_REQUEST);
  }

  private Account register() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    JsonNode body =
        post(
            "/v1/register", DeviceAuthFixtures.register(email, password), null, HttpStatus.CREATED);
    UUID ownerId =
        jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    return new Account(ownerId, body.get("token").asText());
  }

  private static Map<String, Object> abandon(String source, String target) {
    return Map.of(
        "word",
        "abandon",
        "sourceLanguage",
        source,
        "targetLanguage",
        target,
        "meanings",
        List.of(
            Map.of(
                "meaning",
                "terk etmek",
                "sourceSynonyms",
                List.of("leave", "desert"),
                "targetSynonyms",
                List.of("bırakmak"),
                "sourceAntonyms",
                List.of("retain"),
                "targetAntonyms",
                List.of(),
                "examples",
                List.of(
                    Map.of(
                        "sentence",
                        "They abandoned the building.",
                        "translation",
                        "Binayı terk ettiler."))),
            Map.of(
                "meaning",
                "vazgeçmek",
                "sourceSynonyms",
                List.of("give up"),
                "targetSynonyms",
                List.of(),
                "sourceAntonyms",
                List.of(),
                "targetAntonyms",
                List.of(),
                "examples",
                List.of())));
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

  private JsonNode get(String path, String token, HttpStatus status) throws Exception {
    return read(exchange(path, HttpMethod.GET, null, token, status));
  }

  private JsonNode post(String path, Object body, String token, HttpStatus status)
      throws Exception {
    return read(exchange(path, HttpMethod.POST, body, token, status));
  }

  private JsonNode post(String path, Object body, HttpStatus status) throws Exception {
    return post(path, body, null, status);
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
    assertThat(response.getStatusCode()).isEqualTo(expected);
    return response;
  }

  private record Account(UUID ownerId, String token) {}
}
