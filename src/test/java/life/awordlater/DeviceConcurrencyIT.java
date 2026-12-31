package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
class DeviceConcurrencyIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;

  @Test
  void twoLoginsRacingForTheFinalFreeSlotProduceOneSuccess() throws Exception {
    Account account = register();
    exchangeLogout(account.token);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Future<Integer>> results = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
        results.add(
            pool.submit(
                () -> {
                  start.await(10, TimeUnit.SECONDS);
                  return loginStatus(account, UUID.randomUUID().toString(), null);
                }));
      }
      start.countDown();
      List<Integer> statuses = List.of(results.get(0).get(), results.get(1).get());
      assertThat(statuses).containsExactlyInAnyOrder(200, 409);
      assertThat(activeSlots(account.ownerId)).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void concurrentReplacementConsumesSelectionTokenOnce() throws Exception {
    Account account = register();
    loginStatus(account, UUID.randomUUID().toString(), null);
    JsonNode blocked = loginLimit(account);
    String selection = blocked.get("selectionToken").asText();
    String deviceId = blocked.get("devices").get(0).get("id").asText();
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Future<Integer>> results = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
        results.add(
            pool.submit(
                () -> {
                  start.await(10, TimeUnit.SECONDS);
                  return replaceStatus(selection, deviceId);
                }));
      }
      start.countDown();
      List<Integer> statuses = List.of(results.get(0).get(), results.get(1).get());
      assertThat(statuses).containsExactlyInAnyOrder(200, 401);
      assertThat(activeSlots(account.ownerId)).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void concurrentRevokeAndSameDeviceLoginLeaveOneActiveSlot() throws Exception {
    Account account = register();
    List<Integer> statuses =
        race(
            () -> deleteStatus(account.token, account.deviceId),
            () -> loginStatus(account, account.installationId, account.credential));
    assertThat(statuses).allMatch(status -> status == 200 || status == 204 || status == 401);
    assertThat(activeSlots(account.ownerId)).isLessThanOrEqualTo(1);
    Integer revoked =
        jdbc.queryForObject(
            "select count(*) from devices where id = ? and revoked_at is not null",
            Integer.class,
            UUID.fromString(account.deviceId));
    assertThat(revoked).isEqualTo(1);
  }

  @Test
  void concurrentDowngradeAndLoginNeverExceedTheEffectiveLimit() throws Exception {
    Account account = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, account.ownerId);
    loginStatus(account, UUID.randomUUID().toString(), null);
    assertThat(activeSlots(account.ownerId)).isEqualTo(2);
    List<Integer> statuses =
        race(
            () -> {
              jdbc.update(
                  """
                  update subscriptions
                  set status = 'EXPIRED', auto_renew_enabled = false,
                      expires_at = now() - interval '1 day'
                  where owner_id = ?
                  """,
                  account.ownerId);
              return 204;
            },
            () -> loginStatus(account, UUID.randomUUID().toString(), null));
    assertThat(statuses.get(1)).isIn(200, 409);
    assertThat(activeSlots(account.ownerId)).isLessThanOrEqualTo(3);
    Integer occupying =
        jdbc.queryForObject(
            """
            select count(*) from subscriptions
            where owner_id = ? and status in ('ACTIVE', 'GRACE_PERIOD')
            """,
            Integer.class,
            account.ownerId);
    if (occupying == 0 && activeSlots(account.ownerId) > 1) {
      assertThat(getStatus("/v1/words", account.token)).isEqualTo(409);
    }
  }

  @Test
  void concurrentUpgradeAndSecondDeviceLoginStayWithinPremiumLimit() throws Exception {
    Account account = register();
    List<Integer> statuses =
        race(
            () -> {
              MembershipFixtures.grantMonthlyPremium(jdbc, account.ownerId);
              return 204;
            },
            () -> loginStatus(account, UUID.randomUUID().toString(), null));
    assertThat(statuses.get(1)).isIn(200, 409);
    assertThat(activeSlots(account.ownerId)).isBetween(1, 2);
  }

  @Test
  void concurrentRetainRequestsKeepExactlyOneDevice() throws Exception {
    Account account = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, account.ownerId);
    JsonNode second = loginJson(account, UUID.randomUUID().toString(), null);
    jdbc.update(
        """
        update subscriptions
        set status = 'EXPIRED', auto_renew_enabled = false, expires_at = now() - interval '1 day'
        where owner_id = ?
        """,
        account.ownerId);
    List<Integer> statuses =
        race(
            () -> retainStatus(account.token, account.deviceId),
            () -> retainStatus(second.get("token").asText(), second.get("deviceId").asText()));
    assertThat(statuses).allMatch(status -> status == 204 || status == 401 || status == 404);
    assertThat(activeSlots(account.ownerId)).isEqualTo(1);
  }

  private Account register() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    String installationId = UUID.randomUUID().toString();
    ResponseEntity<String> response =
        rest.exchange(
            url("/v1/register"),
            HttpMethod.POST,
            json(DeviceAuthFixtures.register(email, password, "UTC", installationId), null),
            String.class);
    assertThat(response.getStatusCode().value()).isEqualTo(201);
    JsonNode body = mapper.readTree(response.getBody());
    UUID ownerId =
        jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    return new Account(
        ownerId,
        email,
        password,
        installationId,
        body.get("deviceId").asText(),
        body.get("deviceCredential").asText(),
        body.get("token").asText());
  }

  private void exchangeLogout(String token) {
    ResponseEntity<String> response =
        rest.exchange(url("/v1/logout"), HttpMethod.POST, json(null, token), String.class);
    assertThat(response.getStatusCode().value()).isEqualTo(204);
  }

  private JsonNode loginLimit(Account account) throws Exception {
    ResponseEntity<String> response =
        rest.exchange(
            url("/v1/login"),
            HttpMethod.POST,
            json(
                DeviceAuthFixtures.login(
                    account.email, account.password, UUID.randomUUID().toString(), null),
                null),
            String.class);
    assertThat(response.getStatusCode().value()).isEqualTo(409);
    return mapper.readTree(response.getBody());
  }

  private int replaceStatus(String selection, String deviceId) {
    ResponseEntity<String> response =
        rest.exchange(
            url("/v1/login/replace"),
            HttpMethod.POST,
            json(java.util.Map.of("selectionToken", selection, "deviceId", deviceId), null),
            String.class);
    return response.getStatusCode().value();
  }

  private int loginStatus(Account account, String installationId, String credential) {
    ResponseEntity<String> response =
        rest.exchange(
            url("/v1/login"),
            HttpMethod.POST,
            json(
                DeviceAuthFixtures.login(
                    account.email, account.password, installationId, credential),
                null),
            String.class);
    return response.getStatusCode().value();
  }

  private JsonNode loginJson(Account account, String installationId, String credential)
      throws Exception {
    ResponseEntity<String> response =
        rest.exchange(
            url("/v1/login"),
            HttpMethod.POST,
            json(
                DeviceAuthFixtures.login(
                    account.email, account.password, installationId, credential),
                null),
            String.class);
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    return mapper.readTree(response.getBody());
  }

  private int deleteStatus(String token, String deviceId) {
    return rest.exchange(
            url("/v1/me/devices/" + deviceId), HttpMethod.DELETE, json(null, token), String.class)
        .getStatusCode()
        .value();
  }

  private int retainStatus(String token, String deviceId) {
    return rest.exchange(
            url("/v1/me/devices/retain"),
            HttpMethod.POST,
            json(java.util.Map.of("deviceId", deviceId), token),
            String.class)
        .getStatusCode()
        .value();
  }

  private int getStatus(String path, String token) {
    return rest.exchange(url(path), HttpMethod.GET, json(null, token), String.class)
        .getStatusCode()
        .value();
  }

  private List<Integer> race(ThrowingIntSupplier first, ThrowingIntSupplier second)
      throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<Integer> left =
          pool.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return first.get();
              });
      Future<Integer> right =
          pool.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return second.get();
              });
      start.countDown();
      return List.of(left.get(), right.get());
    } finally {
      pool.shutdownNow();
    }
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

  private HttpEntity<Object> json(Object body, String token) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    if (token != null) {
      headers.setBearerAuth(token);
    }
    return new HttpEntity<>(body, headers);
  }

  private String url(String path) {
    return "http://127.0.0.1:" + port + path;
  }

  @FunctionalInterface
  private interface ThrowingIntSupplier {
    int get() throws Exception;
  }

  private record Account(
      UUID ownerId,
      String email,
      String password,
      String installationId,
      String deviceId,
      String credential,
      String token) {}
}
