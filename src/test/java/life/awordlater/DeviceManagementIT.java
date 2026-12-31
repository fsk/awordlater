package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
class DeviceManagementIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;

  @Test
  void freeAndPremiumLimitsSameDeviceReuseAndCredentialProof() throws Exception {
    Account free = register();
    assertThat(deviceCount(free.ownerId)).isEqualTo(1);
    JsonNode blocked =
        login(free.email, free.password, UUID.randomUUID().toString(), null, HttpStatus.CONFLICT);
    assertThat(blocked.get("code").asText()).isEqualTo("DEVICE_LIMIT_REACHED");
    assertThat(blocked.get("selectionToken").asText()).hasSize(64);
    assertThat(blocked.get("devices")).hasSize(1);
    assertThat(blocked.toString()).doesNotContain(free.credential);

    JsonNode reused =
        login(free.email, free.password, free.installationId, free.credential, HttpStatus.OK);
    assertThat(reused.get("deviceId").asText()).isEqualTo(free.deviceId);
    assertThat(activeSlots(free.ownerId)).isEqualTo(1);
    assertThat(sessionCount(free.ownerId)).isEqualTo(2);

    exchange(
        "/v2/login",
        HttpMethod.POST,
        DeviceAuthFixtures.login(free.email, free.password, free.installationId, "b".repeat(64)),
        null,
        HttpStatus.UNAUTHORIZED);

    Account premium = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, premium.ownerId);
    loginNew(premium, HttpStatus.OK);
    loginNew(premium, HttpStatus.OK);
    assertThat(activeSlots(premium.ownerId)).isEqualTo(3);
    loginNew(premium, HttpStatus.CONFLICT);
  }

  @Test
  void listingRenameNotificationsRevocationAndOwnership() throws Exception {
    Account owner = register();
    Account other = register();
    JsonNode listed = get("/v1/me/devices", owner.token, HttpStatus.OK);
    assertThat(listed).hasSize(1);
    assertThat(listed.get(0).get("current").asBoolean()).isTrue();
    assertThat(listed.get(0).has("credentialDigest")).isFalse();
    assertThat(listed.toString()).doesNotContain(owner.credential);

    exchange(
        "/v1/me/devices/" + owner.deviceId,
        HttpMethod.PATCH,
        Map.of("displayName", "Renamed", "notificationsEnabled", false),
        owner.token,
        HttpStatus.OK);
    JsonNode renamed = get("/v1/me/devices", owner.token, HttpStatus.OK);
    assertThat(renamed.get(0).get("displayName").asText()).isEqualTo("Renamed");
    assertThat(renamed.get(0).get("notificationsEnabled").asBoolean()).isFalse();
    assertThat(deviceCount(owner.ownerId)).isEqualTo(1);

    exchange(
        "/v1/me/devices/" + owner.deviceId,
        HttpMethod.PATCH,
        Map.of("displayName", "Stolen"),
        other.token,
        HttpStatus.NOT_FOUND);
    exchange(
        "/v1/me/devices/" + owner.deviceId,
        HttpMethod.DELETE,
        null,
        other.token,
        HttpStatus.NOT_FOUND);

    exchange(
        "/v1/me/devices/" + owner.deviceId,
        HttpMethod.DELETE,
        null,
        owner.token,
        HttpStatus.NO_CONTENT);
    exchange("/v1/me", HttpMethod.GET, null, owner.token, HttpStatus.UNAUTHORIZED);
    exchange(
        "/v1/me/devices/" + owner.deviceId,
        HttpMethod.DELETE,
        null,
        other.token,
        HttpStatus.NOT_FOUND);
  }

  @Test
  void logoutFreesSlotExpiredSessionsLoseAccessAndUnboundSessionsRequireReauth() throws Exception {
    Account account = register();
    exchange("/v1/logout", HttpMethod.POST, null, account.token, HttpStatus.NO_CONTENT);
    JsonNode again =
        login(
            account.email,
            account.password,
            account.installationId,
            account.credential,
            HttpStatus.OK);
    String token = again.get("token").asText();
    jdbc.update(
        "update sessions set expires_at = now() - interval '1 minute' where owner_id = ?",
        account.ownerId);
    exchange("/v1/me", HttpMethod.GET, null, token, HttpStatus.UNAUTHORIZED);

    jdbc.update(
        """
        insert into sessions(id, token_digest, owner_id, expires_at, created_at, updated_at)
        values (?, ?, ?, now() + interval '1 day', now(), now())
        """,
        UUID.randomUUID(),
        "c".repeat(64),
        account.ownerId);
    exchange("/v1/me", HttpMethod.GET, null, "c".repeat(64), HttpStatus.UNAUTHORIZED);
  }

  @Test
  void replacementSelectionAndDowngradeRetainOneDevice() throws Exception {
    Account account = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, account.ownerId);
    JsonNode second = loginNew(account, HttpStatus.OK);
    JsonNode third = loginNew(account, HttpStatus.OK);
    JsonNode blocked =
        login(
            account.email,
            account.password,
            UUID.randomUUID().toString(),
            null,
            HttpStatus.CONFLICT);
    JsonNode replaced =
        post(
            "/v2/login/replace",
            Map.of(
                "selectionToken",
                blocked.get("selectionToken").asText(),
                "deviceId",
                second.get("deviceId").asText()),
            HttpStatus.OK);
    exchange("/v1/me", HttpMethod.GET, null, second.get("token").asText(), HttpStatus.UNAUTHORIZED);
    exchange("/v1/me", HttpMethod.GET, null, replaced.get("token").asText(), HttpStatus.OK);
    post(
        "/v2/login/replace",
        Map.of(
            "selectionToken",
            blocked.get("selectionToken").asText(),
            "deviceId",
            third.get("deviceId").asText()),
        HttpStatus.UNAUTHORIZED);

    jdbc.update(
        """
        update subscriptions
        set status = 'EXPIRED', auto_renew_enabled = false, expires_at = now() - interval '1 day'
        where owner_id = ?
        """,
        account.ownerId);
    exchange(
        "/v1/words", HttpMethod.GET, null, replaced.get("token").asText(), HttpStatus.CONFLICT);
    exchange("/v1/me", HttpMethod.GET, null, replaced.get("token").asText(), HttpStatus.OK);
    postAuth(
        "/v1/me/devices/retain",
        Map.of("deviceId", replaced.get("deviceId").asText()),
        replaced.get("token").asText(),
        HttpStatus.NO_CONTENT);
    exchange("/v1/words", HttpMethod.GET, null, replaced.get("token").asText(), HttpStatus.OK);
    assertThat(activeSlots(account.ownerId)).isEqualTo(1);
    Integer words =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ?", Integer.class, account.ownerId);
    assertThat(words).isZero();
  }

  @Test
  void selectionTokenExpiryReplayAndVocabularyIsolation() throws Exception {
    Account account = register();
    JsonNode blocked =
        login(
            account.email,
            account.password,
            UUID.randomUUID().toString(),
            null,
            HttpStatus.CONFLICT);
    String selection = blocked.get("selectionToken").asText();
    exchange("/v1/me", HttpMethod.GET, null, selection, HttpStatus.UNAUTHORIZED);
    exchange("/v2/words", HttpMethod.GET, null, selection, HttpStatus.UNAUTHORIZED);
    jdbc.update(
        "update device_selection_tokens set expires_at = now() - interval '1 minute' where owner_id = ?",
        account.ownerId);
    post(
        "/v2/login/replace",
        Map.of("selectionToken", selection, "deviceId", account.deviceId),
        HttpStatus.UNAUTHORIZED);
  }

  @Test
  void repeatedRemovalAndRevokedDeviceCannotReloginWithoutCredential() throws Exception {
    Account account = register();
    exchange(
        "/v1/me/devices/" + account.deviceId,
        HttpMethod.DELETE,
        null,
        account.token,
        HttpStatus.NO_CONTENT);
    JsonNode again =
        login(
            account.email,
            account.password,
            account.installationId,
            account.credential,
            HttpStatus.OK);
    assertThat(again.get("deviceId").asText()).isNotEqualTo(account.deviceId);
    exchange(
        "/v1/me/devices/" + again.get("deviceId").asText(),
        HttpMethod.DELETE,
        null,
        again.get("token").asText(),
        HttpStatus.NO_CONTENT);
    exchange(
        "/v1/me/devices/" + again.get("deviceId").asText(),
        HttpMethod.DELETE,
        null,
        again.get("token").asText(),
        HttpStatus.UNAUTHORIZED);
  }

  @Test
  void legacyLoginCannotIssueDeviceFreeSessions() throws Exception {
    exchange(
        "/v1/register",
        HttpMethod.POST,
        Map.of(
            "email",
            UUID.randomUUID() + "@example.org",
            "password",
            UUID.randomUUID().toString(),
            "zone",
            "UTC"),
        null,
        HttpStatus.BAD_REQUEST);
  }

  private Account register() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    String installationId = UUID.randomUUID().toString();
    JsonNode body =
        post(
            "/v2/register",
            DeviceAuthFixtures.register(email, password, "UTC", installationId),
            HttpStatus.CREATED);
    UUID ownerId =
        jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    return new Account(
        ownerId,
        email,
        password,
        installationId,
        body.get("token").asText(),
        body.get("deviceId").asText(),
        body.get("deviceCredential").asText());
  }

  private JsonNode loginNew(Account account, HttpStatus status) throws Exception {
    return login(account.email, account.password, UUID.randomUUID().toString(), null, status);
  }

  private JsonNode login(
      String email, String password, String installationId, String credential, HttpStatus status)
      throws Exception {
    return post(
        "/v2/login", DeviceAuthFixtures.login(email, password, installationId, credential), status);
  }

  private int deviceCount(UUID ownerId) {
    return jdbc.queryForObject(
        "select count(*) from devices where owner_id = ? and revoked_at is null",
        Integer.class,
        ownerId);
  }

  private int sessionCount(UUID ownerId) {
    return jdbc.queryForObject(
        "select count(*) from sessions where owner_id = ?", Integer.class, ownerId);
  }

  private int activeSlots(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select count(distinct devices.id)
        from devices
        join sessions on sessions.device_id = devices.id
        where devices.owner_id = ?
          and devices.revoked_at is null
          and sessions.expires_at > now()
        """,
        Integer.class,
        ownerId);
  }

  private JsonNode get(String path, String token, HttpStatus status) throws Exception {
    return read(exchange(path, HttpMethod.GET, null, token, status));
  }

  private JsonNode post(String path, Object body, HttpStatus status) throws Exception {
    return read(exchange(path, HttpMethod.POST, body, null, status));
  }

  private JsonNode postAuth(String path, Object body, String token, HttpStatus status)
      throws Exception {
    return read(exchange(path, HttpMethod.POST, body, token, status));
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

  private record Account(
      UUID ownerId,
      String email,
      String password,
      String installationId,
      String token,
      String deviceId,
      String credential) {}
}
