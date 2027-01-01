package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.ai.cache.SharedDictionaryCache;
import life.awordlater.ai.dto.request.DictionaryCompleteRequest;
import life.awordlater.ai.model.DictionaryExample;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.PartOfSpeech;
import life.awordlater.ai.model.VocabularyEntryType;
import life.awordlater.ai.provider.MockAiControl;
import life.awordlater.ai.repository.AiQuotaRepository;
import life.awordlater.ai.repository.GenerationCoordinatorRepository;
import life.awordlater.ai.service.AiDictionaryService;
import life.awordlater.ai.service.SharedDictionaryService;
import life.awordlater.shared.exception.BusinessException;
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
import org.springframework.http.HttpStatus;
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
      "awordlater.ai.waiting-deadline=4s"
    })
class AiReliabilityHardeningIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired MockAiControl mockAi;
  @Autowired SharedDictionaryCache cache;
  @Autowired SharedDictionaryService dictionary;
  @Autowired AiQuotaRepository quotaRows;
  @Autowired GenerationCoordinatorRepository generations;
  @Autowired AiDictionaryService dictionaryService;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    mockAi.reset();
    cache.invalidateAll();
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
    http = new AiHttpSupport(rest, mapper, jdbc, port);
  }

  @Test
  void expiredReservationCannotBeConsumedEvenWithoutCleanup() throws Exception {
    AiHttpSupport.Account owner = premium();
    Instant now = Instant.now();
    UUID attempt = UUID.randomUUID();
    UUID reservation =
        quotaRows.reserve(owner.id(), java.time.LocalDate.now(ZoneOffset.UTC), attempt, now, now);
    assertThat(quotaRows.consume(reservation, owner.id(), attempt, now)).isFalse();
    assertThat(quotaRows.consume(reservation, owner.id(), attempt, now.plusMillis(1))).isFalse();
    jdbc.update(
        "update ai_quota_reservations set expires_at = ? where id = ?",
        Timestamp.from(now.plusSeconds(30)),
        reservation);
    assertThat(quotaRows.consume(reservation, owner.id(), attempt, Instant.now())).isTrue();
    assertThat(quotaRows.consume(reservation, owner.id(), attempt, Instant.now())).isFalse();
  }

  @Test
  void usageIgnoresExpiredReservationsWithoutSchedulerCleanup() throws Exception {
    AiHttpSupport.Account owner = premium();
    Instant now = Instant.now();
    quotaRows.reserve(
        owner.id(),
        java.time.LocalDate.now(ZoneOffset.UTC),
        UUID.randomUUID(),
        now.minusSeconds(10),
        now.minusSeconds(1));
    JsonNode usage = http.get("/v1/me/ai-usage", owner.token(), HttpStatus.OK);
    assertThat(usage.get("reserved").asInt()).isZero();
    assertThat(usage.get("remaining").asInt()).isEqualTo(50);
  }

  @Test
  void expiredLeaseCannotPublishAndTakeoverKeepsOneVersion() throws Exception {
    AiHttpSupport.Account owner = premium();
    DictionaryKey key = new DictionaryKey("abandon", "en", "tr");
    Instant now = Instant.now();
    UUID first = UUID.randomUUID();
    generations.tryAcquire(key, first, now.minusSeconds(10), now.minusSeconds(1));
    GenerationCoordinatorRepository.GenerationLease expired = generations.find(key).orElseThrow();
    assertThat(generations.complete(key, first, expired.fencingToken(), Instant.now())).isFalse();
    UUID second = UUID.randomUUID();
    assertThat(generations.tryAcquire(key, second, Instant.now(), Instant.now().plusSeconds(6)))
        .isPresent();
    jdbc.update("delete from shared_dictionary_generations");
    JsonNode generated =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("abandon"),
            owner.token(),
            HttpStatus.OK);
    assertThat(generated.get("status").asText()).isEqualTo("COMPLETED");
    Integer versions =
        jdbc.queryForObject("select count(*) from shared_dictionary_versions", Integer.class);
    assertThat(versions).isEqualTo(1);
    assertThat(generations.complete(key, first, expired.fencingToken(), Instant.now())).isFalse();
  }

  @Test
  void mockOriginIsPersistedAndHiddenFromProductionLookup() throws Exception {
    AiHttpSupport.Account owner = premium();
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        owner.token(),
        HttpStatus.OK);
    String origin =
        jdbc.queryForObject("select content_origin from shared_dictionary_versions", String.class);
    assertThat(origin).isEqualTo("MOCK");
    cache.invalidateAll();
    try (ConfigurableApplicationContext production =
        new SpringApplicationBuilder(AwordlaterApplication.class)
            .profiles("prod")
            .run(
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.flyway.enabled=false",
                "--awordlater.payment.mock.enabled=false",
                "--server.port=0")) {
      SharedDictionaryService productionDictionary =
          production.getBean(SharedDictionaryService.class);
      assertThat(productionDictionary.lookup(new DictionaryKey("abandon", "en", "tr"))).isEmpty();
    }
  }

  @Test
  void contentRevisionAdvancesOnPublishAndInvalidateEvenWithUnchangedClockMillis()
      throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode first =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("book"),
            owner.token(),
            HttpStatus.OK);
    Long revision1 =
        jdbc.queryForObject("select content_revision from shared_dictionary_entries", Long.class);
    dictionary.publish(
        new DictionaryKey("book", "en", "tr"),
        "book",
        VocabularyEntryType.WORD,
        List.of(
            new DictionaryMeaning(
                "kitap",
                PartOfSpeech.NOUN,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new DictionaryExample("The book is new.", "Kitap yeni.")))),
        "MOCK",
        "MOCK");
    Long revision2 =
        jdbc.queryForObject("select content_revision from shared_dictionary_entries", Long.class);
    assertThat(revision2).isGreaterThan(revision1);
    dictionary.invalidate(UUID.fromString(first.get("dictionaryEntryId").asText()));
    Long revision3 =
        jdbc.queryForObject("select content_revision from shared_dictionary_entries", Long.class);
    assertThat(revision3).isGreaterThan(revision2);
    mockAi.setGeneratorMode(MockAiControl.Mode.UNAVAILABLE);
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("book"),
        owner.token(),
        HttpStatus.SERVICE_UNAVAILABLE);
  }

  @Test
  void membershipExpiryDuringGenerationDoesNotDeliverProtectedContent() throws Exception {
    AiHttpSupport.Account owner = premium();
    mockAi.setGeneratorLatency(java.time.Duration.ofMillis(400));
    CountDownLatch started = new CountDownLatch(1);
    Thread worker =
        Thread.ofVirtual()
            .start(
                () -> {
                  started.countDown();
                  try {
                    http.post(
                        "/v1/ai/dictionary/complete",
                        AiHttpSupport.complete("give up"),
                        owner.token(),
                        HttpStatus.FORBIDDEN);
                  } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                  }
                });
    assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
    Thread.sleep(80);
    jdbc.update(
        """
        update subscriptions
        set status = 'REVOKED', auto_renew_enabled = false, revoked_at = now()
        where owner_id = ?
        """,
        owner.id());
    worker.join(5_000);
    Integer used =
        jdbc.queryForObject(
            "select coalesce(sum(successful_count),0) from ai_usage_daily where owner_id = ?",
            Integer.class,
            owner.id());
    assertThat(used).isEqualTo(1);
  }

  @Test
  void deviceRevocationDuringGenerationRejectsDelivery() throws Exception {
    AiHttpSupport.Account owner = premium();
    mockAi.setGeneratorLatency(java.time.Duration.ofMillis(400));
    CountDownLatch started = new CountDownLatch(1);
    Thread worker =
        Thread.ofVirtual()
            .start(
                () -> {
                  started.countDown();
                  try {
                    http.post(
                        "/v1/ai/dictionary/complete",
                        AiHttpSupport.complete("break the ice"),
                        owner.token(),
                        HttpStatus.UNAUTHORIZED);
                  } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                  }
                });
    assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
    Thread.sleep(80);
    jdbc.update("delete from sessions where owner_id = ?", owner.id());
    jdbc.update("update devices set revoked_at = registered_at where owner_id = ?", owner.id());
    worker.join(5_000);
  }

  @Test
  void cacheHitStillConsultsRevisionAndDoesNotConsumeQuota() throws Exception {
    AiHttpSupport.Account owner = premium();
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        owner.token(),
        HttpStatus.OK);
    JsonNode cached =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("abandon"),
            owner.token(),
            HttpStatus.OK);
    assertThat(cached.get("quota").get("used").asInt()).isEqualTo(1);
    assertThat(cache.hits()).isGreaterThanOrEqualTo(1);
  }

  @Test
  void providerSuccessAfterReservationExpiryDoesNotLeaveApprovedOrphan() throws Exception {
    AiHttpSupport.Account owner = premium();
    mockAi.register(
        new DictionaryKey("lateword", "en", "tr"),
        life.awordlater.ai.provider.DictionaryGenerationResult.generated(
            "lateword",
            VocabularyEntryType.WORD,
            List.of(
                new DictionaryMeaning(
                    "anlam",
                    PartOfSpeech.NOUN,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(new DictionaryExample("Late.", "Geç."))))));
    mockAi.setGeneratorLatency(java.time.Duration.ofMillis(500));
    CountDownLatch started = new CountDownLatch(1);
    Thread worker =
        Thread.ofVirtual()
            .start(
                () -> {
                  started.countDown();
                  try {
                    dictionaryService.complete(
                        new AccountPrincipal(owner.id(), ZoneOffset.UTC),
                        new DictionaryCompleteRequest("lateword", "en", "tr", null, null));
                  } catch (BusinessException ignored) {
                    // publication must fail closed after expiry
                  }
                });
    assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
    Thread.sleep(80);
    jdbc.update(
        "update ai_quota_reservations set expires_at = now() - interval '1 second' where owner_id = ?",
        owner.id());
    jdbc.update(
        "update shared_dictionary_generations set lease_until = now() - interval '1 second'");
    worker.join(5_000);
    Integer approved =
        jdbc.queryForObject(
            "select count(*) from shared_dictionary_entries where status = 'APPROVED'",
            Integer.class);
    Integer consumed =
        jdbc.queryForObject(
            "select count(*) from ai_quota_reservations where status = 'CONSUMED'", Integer.class);
    assertThat(approved).isZero();
    assertThat(consumed).isZero();
  }

  private AiHttpSupport.Account premium() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    return owner;
  }
}
