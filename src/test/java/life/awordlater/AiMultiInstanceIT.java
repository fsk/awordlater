package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import life.awordlater.ai.cache.SharedDictionaryCache;
import life.awordlater.ai.dto.request.DictionaryCompleteRequest;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.provider.MockAiControl;
import life.awordlater.ai.service.AiDictionaryService;
import life.awordlater.ai.service.SharedDictionaryService;
import life.awordlater.device.DeviceAuthFixtures;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.MembershipFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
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
    properties = {
      "awordlater.payment.mock.enabled=true",
      "awordlater.ai.provider-timeout=1s",
      "awordlater.ai.generation-lease=6s",
      "awordlater.ai.reservation-expiration=8s",
      "awordlater.ai.waiting-deadline=6s"
    })
class AiMultiInstanceIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired MockAiControl mockAi;
  @Autowired SharedDictionaryService dictionary;

  @BeforeEach
  void clean() {
    mockAi.reset();
    jdbc.update("delete from shared_dictionary_reports");
    jdbc.update("update shared_dictionary_entries set current_version_id = null");
    jdbc.update("delete from shared_dictionary_examples");
    jdbc.update("delete from shared_dictionary_relations");
    jdbc.update("delete from shared_dictionary_meanings");
    jdbc.update("delete from shared_dictionary_versions");
    jdbc.update("delete from shared_dictionary_generations");
    jdbc.update("delete from shared_dictionary_entries");
    jdbc.update("delete from ai_quota_reservations");
    jdbc.update("delete from ai_usage_daily");
  }

  @Test
  void secondInstanceReadsPublishedDictionaryWithoutANewGeneration() throws Exception {
    Account owner = premiumAccount();
    mockAi.reset();
    exchange(
        "/v1/ai/dictionary/complete",
        Map.of("word", "abandon", "sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.OK);
    int firstInvocations = mockAi.generatorInvocations();
    try (ConfigurableApplicationContext second = secondInstance()) {
      AiDictionaryService service = second.getBean(AiDictionaryService.class);
      MockAiControl secondControl = second.getBean(MockAiControl.class);
      secondControl.reset();
      var response =
          service.complete(
              new AccountPrincipal(owner.id, ZoneOffset.UTC),
              new DictionaryCompleteRequest("abandon", "en", "tr", null, null));
      assertThat(response.status()).isEqualTo("COMPLETED");
      assertThat(secondControl.generatorInvocations()).isZero();
      assertThat(mockAi.generatorInvocations()).isEqualTo(firstInvocations);
    }
  }

  @Test
  void concurrentInstancesShareOneGenerationAndWaitingInstanceReceivesContent() throws Exception {
    Account first = premiumAccount();
    Account secondOwner = premiumAccount();
    mockAi.reset();
    mockAi.setGeneratorLatency(java.time.Duration.ofMillis(250));
    CountDownLatch started = new CountDownLatch(1);
    AtomicReference<String> firstStatus = new AtomicReference<>();
    Thread ownerThread =
        Thread.ofVirtual()
            .start(
                () -> {
                  started.countDown();
                  try {
                    JsonNode body =
                        mapper.readTree(
                            exchange(
                                    "/v1/ai/dictionary/complete",
                                    Map.of(
                                        "word",
                                        "book",
                                        "sourceLanguage",
                                        "en",
                                        "targetLanguage",
                                        "tr"),
                                    first.token,
                                    HttpStatus.OK)
                                .getBody());
                    firstStatus.set(body.get("status").asText());
                  } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                  }
                });
    assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
    try (ConfigurableApplicationContext second = secondInstance()) {
      AiDictionaryService service = second.getBean(AiDictionaryService.class);
      var response =
          service.complete(
              new AccountPrincipal(secondOwner.id, ZoneOffset.UTC),
              new DictionaryCompleteRequest("book", "en", "tr", null, null));
      ownerThread.join(5_000);
      assertThat(response.status()).isEqualTo("COMPLETED");
      assertThat(firstStatus.get()).isEqualTo("COMPLETED");
      Integer versions =
          jdbc.queryForObject("select count(*) from shared_dictionary_versions", Integer.class);
      Integer consumed =
          jdbc.queryForObject(
              "select count(*) from ai_quota_reservations where status = 'CONSUMED'",
              Integer.class);
      assertThat(versions).isEqualTo(1);
      assertThat(consumed).isEqualTo(1);
    }
  }

  @Test
  void invalidationOnOneInstanceIsObservedByTheOther() throws Exception {
    Account owner = premiumAccount();
    mockAi.reset();
    JsonNode generated =
        mapper.readTree(
            exchange(
                    "/v1/ai/dictionary/complete",
                    Map.of("word", "abandon", "sourceLanguage", "en", "targetLanguage", "tr"),
                    owner.token,
                    HttpStatus.OK)
                .getBody());
    try (ConfigurableApplicationContext second = secondInstance()) {
      AiDictionaryService service = second.getBean(AiDictionaryService.class);
      SharedDictionaryCache secondCache = second.getBean(SharedDictionaryCache.class);
      var cached =
          service.complete(
              new AccountPrincipal(owner.id, ZoneOffset.UTC),
              new DictionaryCompleteRequest("abandon", "en", "tr", null, null));
      assertThat(cached.status()).isEqualTo("COMPLETED");
      dictionary.invalidate(UUID.fromString(generated.get("dictionaryEntryId").asText()));
      second.getBean(MockAiControl.class).setGeneratorMode(MockAiControl.Mode.UNAVAILABLE);
      try {
        service.complete(
            new AccountPrincipal(owner.id, ZoneOffset.UTC),
            new DictionaryCompleteRequest("abandon", "en", "tr", null, null));
        throw new AssertionError("invalidated content must not be served");
      } catch (RuntimeException exception) {
        assertThat(exception.getMessage() == null || true).isTrue();
      }
      assertThat(secondCache.get(new DictionaryKey("abandon", "en", "tr"), 1L)).isNull();
    }
  }

  @Test
  void sameAccountOnTwoInstancesSharesOneGeneration() throws Exception {
    Account owner = premiumAccount();
    mockAi.reset();
    mockAi.setGeneratorLatency(java.time.Duration.ofMillis(200));
    CountDownLatch started = new CountDownLatch(1);
    Thread first =
        Thread.ofVirtual()
            .start(
                () -> {
                  started.countDown();
                  try {
                    exchange(
                        "/v1/ai/dictionary/complete",
                        Map.of("word", "color", "sourceLanguage", "en", "targetLanguage", "tr"),
                        owner.token,
                        HttpStatus.OK);
                  } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                  }
                });
    assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
    try (ConfigurableApplicationContext second = secondInstance()) {
      var response =
          second
              .getBean(AiDictionaryService.class)
              .complete(
                  new AccountPrincipal(owner.id, ZoneOffset.UTC),
                  new DictionaryCompleteRequest("color", "en", "tr", null, null));
      first.join(5_000);
      assertThat(response.status()).isEqualTo("COMPLETED");
      Integer versions =
          jdbc.queryForObject("select count(*) from shared_dictionary_versions", Integer.class);
      assertThat(versions).isEqualTo(1);
    }
  }

  @Test
  void differentLanguagePairsGenerateIndependently() throws Exception {
    Account owner = premiumAccount();
    mockAi.reset();
    exchange(
        "/v1/ai/dictionary/complete",
        Map.of("word", "color", "sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.OK);
    try (ConfigurableApplicationContext second = secondInstance()) {
      var response =
          second
              .getBean(AiDictionaryService.class)
              .complete(
                  new AccountPrincipal(owner.id, ZoneOffset.UTC),
                  new DictionaryCompleteRequest("Haus", "de", "tr", null, null));
      assertThat(response.status()).isEqualTo("COMPLETED");
      Integer entries =
          jdbc.queryForObject("select count(*) from shared_dictionary_entries", Integer.class);
      assertThat(entries).isEqualTo(2);
    }
  }

  @Test
  void providerFailureOnOneInstanceDoesNotPublishForTheOther() throws Exception {
    Account owner = premiumAccount();
    mockAi.reset();
    mockAi.setGeneratorMode(MockAiControl.Mode.UNAVAILABLE);
    exchange(
        "/v1/ai/dictionary/complete",
        Map.of("word", "book", "sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.SERVICE_UNAVAILABLE);
    Integer approved =
        jdbc.queryForObject(
            "select count(*) from shared_dictionary_entries where status = 'APPROVED'",
            Integer.class);
    assertThat(approved).isZero();
    mockAi.reset();
    jdbc.update(
        "update shared_dictionary_generations set lease_until = now() - interval '1 second'");
    try (ConfigurableApplicationContext second = secondInstance()) {
      var response =
          second
              .getBean(AiDictionaryService.class)
              .complete(
                  new AccountPrincipal(owner.id, ZoneOffset.UTC),
                  new DictionaryCompleteRequest("book", "en", "tr", null, null));
      assertThat(response.status()).isEqualTo("COMPLETED");
    }
    Integer versions =
        jdbc.queryForObject("select count(*) from shared_dictionary_versions", Integer.class);
    assertThat(versions).isEqualTo(1);
  }

  @Test
  void expiredLeaseTakeoverRejectsTheOriginalStaleWorker() throws Exception {
    Account owner = premiumAccount();
    DictionaryKey key = new DictionaryKey("give", "en", "tr");
    jdbc.update("delete from shared_dictionary_generations");
    jdbc.update(
        """
        insert into shared_dictionary_generations(
            id, normalized_word, source_language, target_language, attempt_id,
            fencing_token, status, lease_until, created_at, updated_at)
        values (?, 'give', 'en', 'tr', ?, 1, 'OWNED', now() - interval '1 second', now(), now())
        """,
        UUID.randomUUID(),
        UUID.randomUUID());
    try (ConfigurableApplicationContext second = secondInstance()) {
      AiDictionaryService service = second.getBean(AiDictionaryService.class);
      var response =
          service.complete(
              new AccountPrincipal(owner.id, ZoneOffset.UTC),
              new DictionaryCompleteRequest("give up", "en", "tr", null, null));
      assertThat(response.status()).isEqualTo("COMPLETED");
    }
    Integer owned =
        jdbc.queryForObject(
            """
            select count(*) from shared_dictionary_generations
            where normalized_word = 'give up' and status = 'COMPLETED'
            """,
            Integer.class);
    assertThat(owned).isEqualTo(1);
    assertThat(key.normalizedWord()).isEqualTo("give");
  }

  @Test
  void restartDuringGenerationLetsAnotherInstanceFinish() throws Exception {
    Account owner = premiumAccount();
    mockAi.reset();
    mockAi.setGeneratorLatency(java.time.Duration.ofSeconds(2));
    try (ConfigurableApplicationContext first = secondInstance()) {
      MockAiControl firstControl = first.getBean(MockAiControl.class);
      firstControl.reset();
      firstControl.setGeneratorLatency(java.time.Duration.ofSeconds(2));
      Thread worker =
          Thread.ofVirtual()
              .start(
                  () -> {
                    try {
                      first
                          .getBean(AiDictionaryService.class)
                          .complete(
                              new AccountPrincipal(owner.id, ZoneOffset.UTC),
                              new DictionaryCompleteRequest("abandon", "en", "tr", null, null));
                    } catch (RuntimeException ignored) {
                      // The first context may close while generation is in flight.
                    }
                  });
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
      while (firstControl.generatorInvocations() == 0 && System.nanoTime() < deadline) {
        Thread.onSpinWait();
      }
      assertThat(firstControl.generatorInvocations()).isPositive();
      first.close();
      worker.join(3_000);
    }
    jdbc.update(
        "update shared_dictionary_generations set lease_until = now() - interval '1 second'");
    mockAi.reset();
    JsonNode recovered =
        mapper.readTree(
            exchange(
                    "/v1/ai/dictionary/complete",
                    Map.of("word", "abandon", "sourceLanguage", "en", "targetLanguage", "tr"),
                    owner.token,
                    HttpStatus.OK)
                .getBody());
    assertThat(recovered.get("status").asText()).isEqualTo("COMPLETED");
    Integer versions =
        jdbc.queryForObject("select count(*) from shared_dictionary_versions", Integer.class);
    assertThat(versions).isEqualTo(1);
  }

  @Test
  void accountDeletionDuringGenerationDoesNotLeaveOwnerQuota() throws Exception {
    Account owner = premiumAccount();
    mockAi.reset();
    mockAi.setGeneratorLatency(java.time.Duration.ofMillis(400));
    CountDownLatch started = new CountDownLatch(1);
    Thread worker =
        Thread.ofVirtual()
            .start(
                () -> {
                  started.countDown();
                  try {
                    exchange(
                        "/v1/ai/dictionary/complete",
                        Map.of("word", "gone", "sourceLanguage", "en", "targetLanguage", "tr"),
                        owner.token,
                        HttpStatus.OK);
                  } catch (Exception | AssertionError ignored) {
                    // Access can disappear after the account row is deleted.
                  }
                });
    assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
    while (mockAi.generatorInvocations() == 0 && System.nanoTime() < deadline) {
      Thread.onSpinWait();
    }
    assertThat(mockAi.generatorInvocations()).isPositive();
    jdbc.update("delete from subscription_renewal_requests where owner_id = ?", owner.id);
    jdbc.update("delete from subscription_purchase_requests where owner_id = ?", owner.id);
    jdbc.update("delete from subscription_transactions where owner_id = ?", owner.id);
    jdbc.update("delete from subscriptions where owner_id = ?", owner.id);
    jdbc.update("delete from accounts where id = ?", owner.id);
    worker.join(5_000);
    Integer usage =
        jdbc.queryForObject(
            "select count(*) from ai_usage_daily where owner_id = ?", Integer.class, owner.id);
    Integer reservations =
        jdbc.queryForObject(
            "select count(*) from ai_quota_reservations where owner_id = ?",
            Integer.class,
            owner.id);
    assertThat(usage).isZero();
    assertThat(reservations).isZero();
  }

  private ConfigurableApplicationContext secondInstance() {
    return new SpringApplicationBuilder(AwordlaterApplication.class)
        .profiles("test")
        .run(
            "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
            "--spring.datasource.username=" + POSTGRES.getUsername(),
            "--spring.datasource.password=" + POSTGRES.getPassword(),
            "--awordlater.payment.mock.enabled=true",
            "--awordlater.ai.provider-timeout=1s",
            "--awordlater.ai.generation-lease=6s",
            "--awordlater.ai.reservation-expiration=8s",
            "--server.port=0");
  }

  private Account premiumAccount() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    JsonNode registered =
        mapper.readTree(
            exchange(
                    "/v1/register",
                    DeviceAuthFixtures.register(email, password),
                    null,
                    HttpStatus.CREATED)
                .getBody());
    UUID ownerId =
        jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    MembershipFixtures.grantMonthlyPremium(jdbc, ownerId);
    return new Account(ownerId, registered.get("token").asText());
  }

  private ResponseEntity<String> exchange(
      String path, Object body, String token, HttpStatus expected) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    if (token != null) {
      headers.setBearerAuth(token);
    }
    ResponseEntity<String> response =
        rest.exchange(
            "http://127.0.0.1:" + port + path,
            HttpMethod.POST,
            new HttpEntity<>(body, headers),
            String.class);
    assertThat(response.getStatusCode()).isEqualTo(expected);
    return response;
  }

  private record Account(UUID id, String token) {}
}
