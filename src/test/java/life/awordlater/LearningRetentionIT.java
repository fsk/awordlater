package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.usage.MembershipFixtures;
import life.awordlater.word.VocabularyFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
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
@Import(MutableClockConfiguration.class)
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class LearningRetentionIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired MutableClockConfiguration.MutableClock clock;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    http = new AiHttpSupport(rest, mapper, jdbc, port);
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
  }

  @Test
  void premiumLearnedWordBecomesRetentionCardAfterThirtyDays() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    JsonNode before =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(before.get("status").asText()).isIn("EMPTY", "NO_DUE");
    clock.setInstant(Instant.parse("2026-02-14T12:00:00Z"));
    keepSession(owner);
    JsonNode due =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(due.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(due.get("purpose").asText()).isEqualTo("RETENTION");
    JsonNode success =
        http.post(
            "/v1/learning/flashcards/" + due.get("interactionId").asText() + "/assessment",
            Map.of("result", "REMEMBERED"),
            owner.token(),
            HttpStatus.OK);
    assertThat(success.get("learned").asBoolean()).isTrue();
    Integer stage =
        jdbc.queryForObject(
            "select retention_stage from learning_retention where word_id = ?",
            Integer.class,
            wordId);
    assertThat(stage).isEqualTo(1);
  }

  @Test
  void failedRetentionReturnsTheWordToActiveLearning() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    clock.setInstant(Instant.parse("2026-02-14T12:00:00Z"));
    keepSession(owner);
    JsonNode due =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    JsonNode failed =
        http.post(
            "/v1/learning/flashcards/" + due.get("interactionId").asText() + "/assessment",
            Map.of("result", "NOT_REMEMBERED"),
            owner.token(),
            HttpStatus.OK);
    assertThat(failed.get("learned").asBoolean()).isFalse();
    Boolean learned =
        jdbc.queryForObject(
            "select learned_at is not null from words where id = ?", Boolean.class, wordId);
    assertThat(learned).isFalse();
    String kind =
        jdbc.queryForObject(
            "select scheduled_kind from learning_progress where word_id = ?", String.class, wordId);
    assertThat(kind).isEqualTo("FAILED_RETRY");
  }

  @Test
  void skippedRetentionDoesNotUnlearn() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    clock.setInstant(Instant.parse("2026-02-14T12:00:00Z"));
    keepSession(owner);
    http.post(
        "/v1/learning/flashcards/next",
        Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
        owner.token(),
        HttpStatus.OK);
    Boolean learned =
        jdbc.queryForObject(
            "select learned_at is not null from words where id = ?", Boolean.class, wordId);
    assertThat(learned).isTrue();
  }

  @Test
  void retentionIsNotDueOneInstantBeforeThirtyDays() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    Instant due =
        jdbc.queryForObject(
                "select next_retention_at from learning_retention where word_id = ?",
                Timestamp.class,
                wordId)
            .toInstant();
    clock.setInstant(due.minusMillis(1));
    keepSession(owner);
    JsonNode before =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(before.get("status").asText()).isEqualTo("NO_DUE");
    clock.setInstant(due);
    keepSession(owner);
    JsonNode exact =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(exact.get("purpose").asText()).isEqualTo("RETENTION");
  }

  @Test
  void premiumExpiryKeepsLearnedRetentionProgress() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    jdbc.update(
        """
        update subscriptions
        set status = 'EXPIRED', auto_renew_enabled = false, expires_at = ?
        where owner_id = ?
        """,
        Timestamp.from(clock.instant().minusSeconds(60)),
        owner.id());
    jdbc.update(
        "update subscription_transactions set coverage_end_at = ? where owner_id = ?",
        Timestamp.from(clock.instant().minusSeconds(60)),
        owner.id());
    clock.setInstant(Instant.parse("2026-02-14T12:00:00Z"));
    keepSession(owner);
    http.exchange(
        "/v1/learning/flashcards/next",
        org.springframework.http.HttpMethod.POST,
        Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
        owner.token(),
        HttpStatus.FORBIDDEN);
    Boolean learned =
        jdbc.queryForObject(
            "select learned_at is not null from words where id = ?", Boolean.class, wordId);
    Integer stage =
        jdbc.queryForObject(
            "select retention_stage from learning_retention where word_id = ?",
            Integer.class,
            wordId);
    assertThat(learned).isTrue();
    assertThat(stage).isZero();
  }

  @Test
  void repeatedLearnedRequestDoesNotPostponeRetention() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    Instant first =
        jdbc.queryForObject(
                "select next_retention_at from learning_retention where word_id = ?",
                Timestamp.class,
                wordId)
            .toInstant();
    clock.setInstant(Instant.parse("2026-01-20T12:00:00Z"));
    keepSession(owner);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    Instant second =
        jdbc.queryForObject(
                "select next_retention_at from learning_retention where word_id = ?",
                Timestamp.class,
                wordId)
            .toInstant();
    assertThat(second).isEqualTo(first);
  }

  @Test
  void successfulRetentionSchedulesTheSecondCheckAfterSixtyDays() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    clock.setInstant(Instant.parse("2026-02-14T12:00:00Z"));
    keepSession(owner);
    JsonNode first =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/" + first.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    Instant secondDue =
        jdbc.queryForObject(
                "select next_retention_at from learning_retention where word_id = ?",
                Timestamp.class,
                wordId)
            .toInstant();
    clock.setInstant(secondDue.minusMillis(1));
    keepSession(owner);
    JsonNode before =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(before.get("status").asText()).isEqualTo("NO_DUE");
    clock.setInstant(secondDue);
    keepSession(owner);
    JsonNode due =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(due.get("purpose").asText()).isEqualTo("RETENTION");
    http.post(
        "/v1/learning/flashcards/" + due.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    Integer stage =
        jdbc.queryForObject(
            "select retention_stage from learning_retention where word_id = ?",
            Integer.class,
            wordId);
    assertThat(stage).isEqualTo(2);
  }

  @Test
  void premiumReactivationResumesOverdueRetentionWithoutSyntheticHistory() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    jdbc.update(
        """
        update subscriptions
        set status = 'EXPIRED', auto_renew_enabled = false, expires_at = ?
        where owner_id = ?
        """,
        Timestamp.from(clock.instant().minusSeconds(60)),
        owner.id());
    jdbc.update(
        "update subscription_transactions set coverage_end_at = ? where owner_id = ?",
        Timestamp.from(clock.instant().minusSeconds(60)),
        owner.id());
    clock.setInstant(Instant.parse("2026-02-14T12:00:00Z"));
    keepSession(owner);
    jdbc.update(
        """
        update subscriptions
        set status = 'ACTIVE', auto_renew_enabled = true, expires_at = ?
        where owner_id = ?
        """,
        Timestamp.from(Instant.parse("2030-01-01T00:00:00Z")),
        owner.id());
    jdbc.update(
        "update subscription_transactions set coverage_end_at = ? where owner_id = ?",
        Timestamp.from(Instant.parse("2030-01-01T00:00:00Z")),
        owner.id());
    JsonNode due =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(due.get("purpose").asText()).isEqualTo("RETENTION");
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where owner_id = ?", Integer.class, owner.id());
    assertThat(history).isZero();
  }

  @Test
  void freeLearnedWordsDoNotEnterRetentionSelection() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    clock.setInstant(Instant.parse("2026-03-01T12:00:00Z"));
    keepSession(owner);
    JsonNode empty =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    assertThat(empty.get("status").asText()).isEqualTo("EMPTY");
  }

  private AiHttpSupport.Account premium() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    return owner;
  }

  private void add(AiHttpSupport.Account owner, String word) throws Exception {
    http.post(
        "/v1/words", VocabularyFixtures.payload(word, "anlam"), owner.token(), HttpStatus.CREATED);
  }

  private UUID wordId(AiHttpSupport.Account owner) {
    return jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
  }

  private void keepSession(AiHttpSupport.Account owner) {
    jdbc.update(
        "update sessions set expires_at = ? where owner_id = ?",
        Timestamp.from(clock.instant().plus(Duration.ofDays(30))),
        owner.id());
  }
}
