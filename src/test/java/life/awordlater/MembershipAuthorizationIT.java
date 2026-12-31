package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionService;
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
class MembershipAuthorizationIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired SubscriptionService subscriptions;
  @Autowired EntitlementService entitlements;

  @Test
  void registrationAndProfileFieldsCannotGrantPremium() throws Exception {
    Map<String, Object> user =
        Map.of(
            "email",
            UUID.randomUUID() + "@example.org",
            "password",
            UUID.randomUUID().toString(),
            "zone",
            "UTC",
            "premium",
            true);
    String token =
        post(
                "/v1/register",
                life.awordlater.device.DeviceAuthFixtures.register(
                    String.valueOf(user.get("email")), String.valueOf(user.get("password"))),
                HttpStatus.CREATED)
            .get("token")
            .asText();
    JsonNode me = get("/v1/me", token, HttpStatus.OK);
    assertThat(me.get("premium").asBoolean()).isFalse();
    UUID ownerId =
        jdbc.queryForObject(
            "select id from accounts where email = ?", UUID.class, user.get("email"));
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    Integer premiumColumns =
        jdbc.queryForObject(
            """
            select count(*) from information_schema.columns
            where table_name = 'accounts' and column_name = 'premium'
            """,
            Integer.class);
    assertThat(premiumColumns).isZero();
  }

  @Test
  void anotherAccountsSubscriptionCannotGrantOrLeakMembership() throws Exception {
    Session first = register();
    Session second = register();
    subscriptions.purchase(first.ownerId(), "iso-" + first.ownerId(), SubscriptionPlan.MONTHLY);
    assertThat(get("/v1/me", first.token(), HttpStatus.OK).get("premium").asBoolean()).isTrue();
    assertThat(get("/v1/me", second.token(), HttpStatus.OK).get("premium").asBoolean()).isFalse();
    subscriptions.refundFull(
        first.ownerId(),
        jdbc.queryForObject(
            """
            select provider_transaction_id from subscription_transactions
            where owner_id = ? and event_type = 'PURCHASE_SUCCEEDED'
            """,
            String.class,
            first.ownerId()));
    assertThat(get("/v1/me", second.token(), HttpStatus.OK).get("premium").asBoolean()).isFalse();
    assertThat(entitlements.resolve(second.ownerId()).isPremium()).isFalse();
  }

  @Test
  void expiredLoggedOutAndInvalidSessionsStayUnauthorized() throws Exception {
    Session session = register();
    get("/v1/me", session.token(), HttpStatus.OK);
    exchange("/v1/logout", HttpMethod.POST, null, session.token(), HttpStatus.NO_CONTENT);
    get("/v1/me", session.token(), HttpStatus.UNAUTHORIZED);
    get("/v1/me", "not-a-token", HttpStatus.UNAUTHORIZED);
    get("/v1/me", null, HttpStatus.UNAUTHORIZED);

    Session expired = register();
    jdbc.update(
        "update sessions set expires_at = timestamptz '2020-01-01 00:00:00+00' where owner_id = ?",
        expired.ownerId());
    get("/v1/me", expired.token(), HttpStatus.UNAUTHORIZED);
  }

  private Session register() throws Exception {
    Map<String, String> user =
        Map.of(
            "email",
            UUID.randomUUID() + "@example.org",
            "password",
            UUID.randomUUID().toString(),
            "zone",
            "UTC");
    String token =
        post(
                "/v1/register",
                life.awordlater.device.DeviceAuthFixtures.register(
                    String.valueOf(user.get("email")), String.valueOf(user.get("password"))),
                HttpStatus.CREATED)
            .get("token")
            .asText();
    UUID ownerId =
        jdbc.queryForObject(
            "select id from accounts where email = ?", UUID.class, user.get("email"));
    return new Session(ownerId, token);
  }

  private JsonNode post(String path, Object body, HttpStatus status) throws Exception {
    return read(exchange(path, HttpMethod.POST, body, null, status));
  }

  private JsonNode get(String path, String token, HttpStatus status) throws Exception {
    return read(exchange(path, HttpMethod.GET, null, token, status));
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

  private record Session(UUID ownerId, String token) {}
}
