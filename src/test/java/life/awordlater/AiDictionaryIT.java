package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import life.awordlater.ai.provider.MockAiControl;
import life.awordlater.device.DeviceAuthFixtures;
import life.awordlater.usage.MembershipFixtures;
import org.junit.jupiter.api.BeforeEach;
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
class AiDictionaryIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired MockAiControl mockAi;

  @BeforeEach
  void reset() {
    mockAi.reset();
  }

  @Test
  void freeUserCannotGenerateOrReadSharedDictionary() throws Exception {
    Account free = register();
    post("/v1/ai/dictionary/complete", complete("abandon"), free.token, HttpStatus.FORBIDDEN);
    Account premium = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, premium.id);
    JsonNode generated =
        post("/v1/ai/dictionary/complete", complete("abandon"), premium.token, HttpStatus.OK);
    assertThat(generated.get("status").asText()).isEqualTo("COMPLETED");
    post("/v1/ai/dictionary/complete", complete("abandon"), free.token, HttpStatus.FORBIDDEN);
  }

  @Test
  void premiumGenerationPersistsSharedContentWithoutCreatingPersonalWords() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    JsonNode generated =
        post("/v1/ai/dictionary/complete", complete("abandon"), owner.token, HttpStatus.OK);
    assertThat(generated.get("meanings")).isNotEmpty();
    assertThat(generated.get("quota").get("used").asInt()).isEqualTo(1);
    Integer words =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ?", Integer.class, owner.id);
    assertThat(words).isZero();
    int invocations = mockAi.generatorInvocations();
    JsonNode cached =
        post("/v1/ai/dictionary/complete", complete("Abandon"), owner.token, HttpStatus.OK);
    assertThat(cached.get("dictionaryEntryId").asText())
        .isEqualTo(generated.get("dictionaryEntryId").asText());
    assertThat(cached.get("quota").get("used").asInt()).isEqualTo(1);
    assertThat(mockAi.generatorInvocations()).isEqualTo(invocations);
    JsonNode usage = get("/v1/me/ai-usage", owner.token, HttpStatus.OK);
    assertThat(usage.get("used").asInt()).isEqualTo(1);
    post(
        "/v1/ai/dictionary/" + generated.get("dictionaryEntryId").asText() + "/reports",
        Map.of("version", 1, "category", "INCORRECT_TRANSLATION", "description", "check"),
        owner.token,
        HttpStatus.NO_CONTENT);
  }

  @Test
  void spellingSuggestionDoesNotConsumeQuota() throws Exception {
    Account owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    JsonNode suggestion =
        post("/v1/ai/dictionary/complete", complete("abondon"), owner.token, HttpStatus.OK);
    assertThat(suggestion.get("status").asText()).isEqualTo("SPELLING_SUGGESTION");
    assertThat(suggestion.get("suggestedWord").asText()).isEqualTo("abandon");
    JsonNode usage = get("/v1/me/ai-usage", owner.token, HttpStatus.OK);
    assertThat(usage.get("used").asInt()).isZero();
  }

  @Test
  void anonymousRequestIsRejected() throws Exception {
    post("/v1/ai/dictionary/complete", complete("abandon"), null, HttpStatus.UNAUTHORIZED);
  }

  private static Map<String, Object> complete(String word) {
    return Map.of("word", word, "sourceLanguage", "en", "targetLanguage", "tr");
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

  private JsonNode get(String path, String token, HttpStatus expected) throws Exception {
    return read(exchange(path, HttpMethod.GET, null, token, expected));
  }

  private JsonNode post(String path, Object body, String token, HttpStatus expected)
      throws Exception {
    return read(exchange(path, HttpMethod.POST, body, token, expected));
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

  private record Account(UUID id, String token) {}
}
