package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ApiContractTest {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;

  @Autowired TestRestTemplate rest;

  @Autowired ObjectMapper mapper;

  @Test
  void preservesAuthWordQuotaAndPlanContracts() throws Exception {
    Map<String, String> user =
        Map.of(
            "email",
            UUID.randomUUID() + "@example.org",
            "password",
            UUID.randomUUID().toString(),
            "zone",
            "UTC");
    String installationId = UUID.randomUUID().toString();
    var registered =
        post(
            "/v2/register",
            life.awordlater.device.DeviceAuthFixtures.register(
                user.get("email"), user.get("password"), user.get("zone"), installationId),
            null,
            HttpStatus.CREATED);
    String token = registered.get("token").asText();
    post(
        "/v2/register",
        life.awordlater.device.DeviceAuthFixtures.register(
            user.get("email"), user.get("password"), user.get("zone"), installationId),
        null,
        HttpStatus.CONFLICT);
    post(
        "/v2/login",
        life.awordlater.device.DeviceAuthFixtures.login(
            user.get("email"),
            user.get("password"),
            installationId,
            registered.get("deviceCredential").asText()),
        null,
        HttpStatus.OK);
    String other =
        post(
                "/v2/register",
                life.awordlater.device.DeviceAuthFixtures.register(
                    "x" + user.get("email"), user.get("password")),
                null,
                HttpStatus.CREATED)
            .get("token")
            .asText();

    exchange("/v1/words", HttpMethod.GET, null, null, HttpStatus.UNAUTHORIZED);

    Map<String, Object> word =
        Map.of(
            "word", "Eventually",
            "meanings", List.of("Sonunda", "Nihayetinde"),
            "synonyms", List.of("Ultimately"));
    exchange(
        "/v1/words",
        HttpMethod.POST,
        Map.of("word", "Eventually", "meanings", List.of()),
        token,
        HttpStatus.BAD_REQUEST);
    JsonNode entry = post("/v1/words", word, token, HttpStatus.CREATED);
    String wordPath = "/v1/words/" + entry.get("id").asText();
    exchange(wordPath, HttpMethod.PUT, word, other, HttpStatus.NOT_FOUND);
    exchange(wordPath, HttpMethod.DELETE, null, other, HttpStatus.NOT_FOUND);
    assertThat(get("/v1/words", other).isEmpty()).isTrue();
    exchange(wordPath, HttpMethod.PUT, word, token, HttpStatus.OK);
    exchange(wordPath, HttpMethod.DELETE, null, token, HttpStatus.NO_CONTENT);

    ConcurrentLinkedQueue<Integer> statuses = new ConcurrentLinkedQueue<>();
    try (var pool = Executors.newFixedThreadPool(5)) {
      List<Future<?>> futures = new ArrayList<>();
      for (int index = 0; index < 14; index++) {
        int wordIndex = index;
        futures.add(
            pool.submit(
                () ->
                    statuses.add(
                        exchange(
                                "/v1/words",
                                HttpMethod.POST,
                                Map.of(
                                    "word",
                                    String.valueOf(wordIndex),
                                    "meanings",
                                    List.of("anlam")),
                                token,
                                null)
                            .getStatusCode()
                            .value())));
      }
      for (Future<?> future : futures) {
        future.get();
      }
    }
    assertThat(statuses.stream().filter(status -> status == 201).count()).isEqualTo(9);
    assertThat(statuses.stream().filter(status -> status == 429).count()).isEqualTo(5);
    assertThat(get("/v1/words", token)).hasSize(9);
    assertThat(get("/v1/me", token).get("used").get("additions").asInt()).isEqualTo(10);

    Instant start = Instant.now().plus(2, ChronoUnit.MINUTES);
    if (start.atZone(java.time.ZoneOffset.UTC).getHour() == 23) {
      start = start.plus(1, ChronoUnit.HOURS);
    }
    Map<String, Object> plan = Map.of("start", start.toString(), "minutes", 12, "count", 10);
    String planPath = "/v1/plans/" + UUID.randomUUID();
    JsonNode events = put(planPath, plan, token, HttpStatus.OK);
    assertThat(events).hasSize(10);
    assertThat(put(planPath, plan, token, HttpStatus.OK)).isEqualTo(events);
    exchange(
        planPath,
        HttpMethod.PUT,
        Map.of("start", start.toString(), "minutes", 12, "count", 3),
        token,
        HttpStatus.CONFLICT);
    exchange(
        "/v1/plans/" + UUID.randomUUID(),
        HttpMethod.PUT,
        plan,
        token,
        HttpStatus.TOO_MANY_REQUESTS);

    exchange("/v1/logout", HttpMethod.POST, null, token, HttpStatus.NO_CONTENT);
    exchange("/v1/me", HttpMethod.GET, null, token, HttpStatus.UNAUTHORIZED);
  }

  private JsonNode post(String path, Object body, String token, HttpStatus status)
      throws Exception {
    return readBody(exchange(path, HttpMethod.POST, body, token, status));
  }

  private JsonNode put(String path, Object body, String token, HttpStatus status) throws Exception {
    return readBody(exchange(path, HttpMethod.PUT, body, token, status));
  }

  private JsonNode get(String path, String token) throws Exception {
    return readBody(exchange(path, HttpMethod.GET, null, token, HttpStatus.OK));
  }

  private JsonNode readBody(ResponseEntity<String> response) throws Exception {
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
}
