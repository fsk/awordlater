package life.awordlater.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import life.awordlater.device.DeviceAuthFixtures;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

public final class AiHttpSupport {

  private final TestRestTemplate rest;
  private final ObjectMapper mapper;
  private final JdbcTemplate jdbc;
  private final int port;

  public AiHttpSupport(TestRestTemplate rest, ObjectMapper mapper, JdbcTemplate jdbc, int port) {
    this.rest = rest;
    this.mapper = mapper;
    this.jdbc = jdbc;
    this.port = port;
  }

  public Account register() throws Exception {
    return register("UTC");
  }

  public Account register(String zone) throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    JsonNode body =
        post(
            "/v1/register",
            DeviceAuthFixtures.register(email, password, zone, UUID.randomUUID().toString()),
            null,
            HttpStatus.CREATED);
    UUID id = jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    return new Account(id, body.get("token").asText());
  }

  public static Map<String, Object> complete(String word) {
    return complete(word, "en", "tr");
  }

  public static Map<String, Object> complete(String word, String source, String target) {
    return Map.of("word", word, "sourceLanguage", source, "targetLanguage", target);
  }

  public JsonNode get(String path, String token, HttpStatus expected) throws Exception {
    return read(exchange(path, HttpMethod.GET, null, token, expected));
  }

  public JsonNode post(String path, Object body, String token, HttpStatus expected)
      throws Exception {
    return read(exchange(path, HttpMethod.POST, body, token, expected));
  }

  public JsonNode put(String path, Object body, String token, HttpStatus expected)
      throws Exception {
    return read(exchange(path, HttpMethod.PUT, body, token, expected));
  }

  public ResponseEntity<String> exchange(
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

  public JsonNode read(ResponseEntity<String> response) throws Exception {
    String body = response.getBody();
    return body == null || body.isBlank() ? mapper.nullNode() : mapper.readTree(body);
  }

  public record Account(UUID id, String token) {}
}
