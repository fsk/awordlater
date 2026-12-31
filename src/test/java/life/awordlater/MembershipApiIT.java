package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.service.SubscriptionService;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@ActiveProfiles("test")
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
@Import(MutableClockConfiguration.class)
class MembershipApiIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired SubscriptionService subscriptions;
  @Autowired MutableClockConfiguration.MutableClock clock;

  @Test
  void getMeDerivesPremiumFromEntitlementAndKeepsThePublicContract() throws Exception {
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
    Session free = register();
    JsonNode freeMe = getMe(free.token());
    assertMeContract(freeMe, false);

    subscriptions.purchase(free.ownerId(), "m-" + free.ownerId(), SubscriptionPlan.MONTHLY);
    assertMeContract(getMe(free.token()), true);

    Session yearly = register();
    subscriptions.purchase(yearly.ownerId(), "y-" + yearly.ownerId(), SubscriptionPlan.YEARLY);
    assertMeContract(getMe(yearly.token()), true);

    Session lifetime = register();
    subscriptions.purchase(
        lifetime.ownerId(), "l-" + lifetime.ownerId(), SubscriptionPlan.LIFETIME);
    assertMeContract(getMe(lifetime.token()), true);

    Session cancelled = register();
    subscriptions.purchase(
        cancelled.ownerId(), "c-" + cancelled.ownerId(), SubscriptionPlan.MONTHLY);
    subscriptions.cancelAutoRenewal(cancelled.ownerId());
    assertMeContract(getMe(cancelled.token()), true);

    Session expired = register();
    subscriptions.purchase(expired.ownerId(), "e-" + expired.ownerId(), SubscriptionPlan.MONTHLY);
    Instant expiry = occupyingExpiry(expired.ownerId());
    clock.setInstant(expiry);
    assertMeContract(getMe(expired.token()), false);
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));

    Session grace = register();
    subscriptions.purchase(grace.ownerId(), "g-" + grace.ownerId(), SubscriptionPlan.MONTHLY);
    Instant graceExpiry = occupyingExpiry(grace.ownerId());
    clock.setInstant(graceExpiry);
    subscriptions.failRenewal(grace.ownerId());
    assertMeContract(getMe(grace.token()), true);
    clock.setInstant(graceExpiry.plusSeconds(72 * 60 * 60));
    assertMeContract(getMe(grace.token()), false);
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));

    Session refunded = register();
    subscriptions.purchase(refunded.ownerId(), "r-" + refunded.ownerId(), SubscriptionPlan.MONTHLY);
    subscriptions.refundFull(
        refunded.ownerId(),
        SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, refunded.ownerId()));
    assertMeContract(getMe(refunded.token()), false);

    Session revoked = register();
    subscriptions.purchase(revoked.ownerId(), "v-" + revoked.ownerId(), SubscriptionPlan.MONTHLY);
    subscriptions.revoke(revoked.ownerId());
    assertMeContract(getMe(revoked.token()), false);

    Session future = register();
    subscriptions.purchase(future.ownerId(), "f-" + future.ownerId(), SubscriptionPlan.MONTHLY);
    Instant february = occupyingExpiry(future.ownerId());
    clock.setInstant(february.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(future.ownerId());
    String februaryPayment =
        SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, future.ownerId());
    subscriptions.refundFull(future.ownerId(), februaryPayment);
    clock.setInstant(february.minusSeconds(60));
    assertMeContract(getMe(future.token()), true);
    clock.setInstant(february);
    assertMeContract(getMe(future.token()), false);
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));

    Session lifetimeRefund = register();
    subscriptions.purchase(
        lifetimeRefund.ownerId(), "lr-" + lifetimeRefund.ownerId(), SubscriptionPlan.MONTHLY);
    subscriptions.purchase(
        lifetimeRefund.ownerId(), "ll-" + lifetimeRefund.ownerId(), SubscriptionPlan.LIFETIME);
    assertMeContract(getMe(lifetimeRefund.token()), true);
    subscriptions.refundFull(
        lifetimeRefund.ownerId(),
        SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, lifetimeRefund.ownerId()));
    assertMeContract(getMe(lifetimeRefund.token()), true);

    Session disconnected = register();
    subscriptions.purchase(
        disconnected.ownerId(), "d-" + disconnected.ownerId(), SubscriptionPlan.MONTHLY);
    Instant januaryEnd = occupyingExpiry(disconnected.ownerId());
    clock.setInstant(januaryEnd.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(disconnected.ownerId());
    String januaryPayment =
        jdbc.queryForObject(
            """
            select provider_transaction_id from subscription_transactions
            where owner_id = ? and event_type = 'PURCHASE_SUCCEEDED'
            """,
            String.class,
            disconnected.ownerId());
    subscriptions.refundFull(disconnected.ownerId(), januaryPayment);
    clock.setInstant(januaryEnd.minusSeconds(60));
    assertMeContract(getMe(disconnected.token()), false);
    clock.setInstant(januaryEnd);
    assertMeContract(getMe(disconnected.token()), true);
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));

    Session superseded = register();
    subscriptions.purchase(
        superseded.ownerId(), "s-" + superseded.ownerId(), SubscriptionPlan.MONTHLY);
    subscriptions.purchase(
        superseded.ownerId(), "sl-" + superseded.ownerId(), SubscriptionPlan.LIFETIME);
    assertMeContract(getMe(superseded.token()), true);
  }

  @Test
  void anonymousMeIsUnauthorized() {
    exchange("/v1/me", HttpMethod.GET, null, null, HttpStatus.UNAUTHORIZED);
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
                    user.get("email"),
                    user.get("password"),
                    user.get("zone"),
                    UUID.randomUUID().toString()),
                HttpStatus.CREATED)
            .get("token")
            .asText();
    UUID ownerId =
        jdbc.queryForObject(
            "select id from accounts where email = ?", UUID.class, user.get("email"));
    jdbc.update(
        "update sessions set expires_at = timestamptz '2030-01-01 00:00:00+00' where owner_id = ?",
        ownerId);
    return new Session(ownerId, token);
  }

  private JsonNode getMe(String token) throws Exception {
    return read(exchange("/v1/me", HttpMethod.GET, null, token, HttpStatus.OK));
  }

  private void assertMeContract(JsonNode me, boolean premium) {
    assertThat(me.fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder("premium", "day", "zone", "used");
    assertThat(me.get("premium").asBoolean()).isEqualTo(premium);
    assertThat(me.get("zone").asText()).isEqualTo("UTC");
    assertThat(me.get("used").fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder("additions", "reminders");
  }

  private Instant occupyingExpiry(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select expires_at from subscriptions
        where owner_id = ? and status in ('ACTIVE', 'GRACE_PERIOD')
        """,
        (rs, row) -> rs.getTimestamp(1).toInstant(),
        ownerId);
  }

  private JsonNode post(String path, Object body, HttpStatus status) throws Exception {
    return read(exchange(path, HttpMethod.POST, body, null, status));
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
