package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.learning.service.ObjectiveOutcomeService;
import life.awordlater.usage.MembershipFixtures;
import life.awordlater.word.VocabularyFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpMethod;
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
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class LearningIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired ObjectiveOutcomeService outcomes;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    http = new AiHttpSupport(rest, mapper, jdbc, port);
  }

  @Test
  void emptyVocabularyReturnsDocumentedEmptyState() throws Exception {
    AiHttpSupport.Account owner = http.register();
    JsonNode empty = next(owner, "RANDOM");
    assertThat(empty.get("status").asText()).isEqualTo("EMPTY");
    assertThat(empty.get("reason").asText()).isEqualTo("NO_VOCABULARY");
  }

  @Test
  void randomCycleDoesNotRepeatUntilExhaustionAndReplayStaysStable() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    add(owner, "beta");
    add(owner, "gamma");
    Set<String> firstCycle = new HashSet<>();
    UUID request = UUID.randomUUID();
    JsonNode first = next(owner, "RANDOM", request);
    firstCycle.add(first.get("word").asText());
    JsonNode replay = next(owner, "RANDOM", request);
    assertThat(replay.get("interactionId").asText()).isEqualTo(first.get("interactionId").asText());
    String last = first.get("word").asText();
    for (int i = 0; i < 2; i++) {
      last = next(owner, "RANDOM").get("word").asText();
      firstCycle.add(last);
    }
    assertThat(firstCycle).containsExactlyInAnyOrder("alpha", "beta", "gamma");
    String fourth = next(owner, "RANDOM").get("word").asText();
    assertThat(Set.of("alpha", "beta", "gamma")).contains(fourth);
    assertThat(fourth).isNotEqualTo(last);
  }

  @Test
  void assessmentIsIdempotentAndLearnedWordsLeaveThePool() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    JsonNode card = next(owner, "RANDOM");
    JsonNode assessed =
        http.post(
            "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
            Map.of("result", "REMEMBERED"),
            owner.token(),
            HttpStatus.OK);
    assertThat(assessed.get("learned").asBoolean()).isFalse();
    assertThat(assessed.get("learnedSuggested").asBoolean()).isFalse();
    assertThat(assessed.get("nextReviewAt").isNull()).isTrue();
    JsonNode replay =
        http.post(
            "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
            Map.of("result", "REMEMBERED"),
            owner.token(),
            HttpStatus.OK);
    assertThat(replay.get("rememberedCount").asInt()).isEqualTo(1);
    http.exchange(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        HttpMethod.POST,
        Map.of("result", "NOT_REMEMBERED"),
        owner.token(),
        HttpStatus.CONFLICT);
    http.put(
        "/v1/words/" + card.get("wordId").asText() + "/learned",
        Map.of("learned", true),
        owner.token(),
        HttpStatus.OK);
    JsonNode empty = next(owner, "RANDOM");
    assertThat(empty.get("status").asText()).isEqualTo("EMPTY");
    assertThat(empty.get("reason").asText()).isEqualTo("ALL_LEARNED");
    JsonNode listed = http.get("/v1/words?learned=true", owner.token(), HttpStatus.OK);
    assertThat(listed.get("items")).hasSize(1);
    http.put(
        "/v1/words/" + card.get("wordId").asText() + "/learned",
        Map.of("learned", false),
        owner.token(),
        HttpStatus.OK);
    assertThat(next(owner, "RANDOM").get("status").asText()).isEqualTo("DELIVERED");
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where owner_id = ?", Integer.class, owner.id());
    assertThat(history).isEqualTo(1);
  }

  @Test
  void freeCannotUseSpacedRepetitionAndPremiumCan() throws Exception {
    AiHttpSupport.Account free = http.register();
    add(free, "alpha");
    http.post(
        "/v1/learning/flashcards/next",
        Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
        free.token(),
        HttpStatus.FORBIDDEN);
    MembershipFixtures.grantMonthlyPremium(jdbc, free.id());
    JsonNode card =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            free.token(),
            HttpStatus.OK);
    assertThat(card.get("status").asText()).isEqualTo("DELIVERED");
    JsonNode progress = http.get("/v1/learning/progress", free.token(), HttpStatus.OK);
    assertThat(progress.get("availableModes").toString()).contains("SPACED_REPETITION");
    JsonNode assessed =
        http.post(
            "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
            Map.of("result", "REMEMBERED"),
            free.token(),
            HttpStatus.OK);
    assertThat(assessed.get("nextReviewAt").isNull()).isFalse();
    JsonNode noDue =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            free.token(),
            HttpStatus.OK);
    assertThat(noDue.get("status").asText()).isEqualTo("NO_DUE");
  }

  @Test
  void fiveObjectiveDaysSuggestLearnedWithoutChangingState() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    UUID wordId =
        UUID.fromString(
            http.get("/v1/words", owner.token(), HttpStatus.OK)
                .get("items")
                .get(0)
                .get("id")
                .asText());
    LocalDate today = LocalDate.now(ZoneOffset.UTC);
    for (int day = 0; day < 5; day++) {
      jdbc.update(
          """
          insert into learning_objective_days(owner_id, word_id, local_date, recorded_at)
          values (?, ?, ?, now())
          """,
          owner.id(),
          wordId,
          today.minusDays(day));
    }
    assertThat(outcomes.recordCorrect(owner.id(), wordId, "TEST", UUID.randomUUID())).isFalse();
    JsonNode progress = http.get("/v1/learning/progress/" + wordId, owner.token(), HttpStatus.OK);
    assertThat(progress.get("learned").asBoolean()).isFalse();
    assertThat(progress.get("learnedSuggested").asBoolean()).isTrue();
    JsonNode card = next(owner, "RANDOM");
    JsonNode assessed =
        http.post(
            "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
            Map.of("result", "REMEMBERED"),
            owner.token(),
            HttpStatus.OK);
    assertThat(assessed.get("learnedSuggested").asBoolean()).isTrue();
    assertThat(assessed.get("learned").asBoolean()).isFalse();
  }

  @Test
  void selfAssessmentDoesNotCreateObjectiveDays() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    JsonNode card = next(owner, "RANDOM");
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    Integer days =
        jdbc.queryForObject(
            "select count(*) from learning_objective_days where owner_id = ?",
            Integer.class,
            owner.id());
    assertThat(days).isZero();
  }

  @Test
  void conflictingRequestModeIsRejected() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    add(owner, "alpha");
    UUID request = UUID.randomUUID();
    next(owner, "RANDOM", request);
    http.post(
        "/v1/learning/flashcards/next",
        Map.of("requestId", request, "mode", "SPACED_REPETITION"),
        owner.token(),
        HttpStatus.CONFLICT);
  }

  @Test
  void recycledVocabularyReturnsAllRecycled() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    UUID wordId =
        UUID.fromString(
            http.get("/v1/words", owner.token(), HttpStatus.OK)
                .get("items")
                .get(0)
                .get("id")
                .asText());
    http.exchange(
        "/v1/words/" + wordId, HttpMethod.DELETE, null, owner.token(), HttpStatus.NO_CONTENT);
    JsonNode empty = next(owner, "RANDOM");
    assertThat(empty.get("status").asText()).isEqualTo("EMPTY");
    assertThat(empty.get("reason").asText()).isEqualTo("ALL_RECYCLED");
  }

  @Test
  void practiceDoesNotConsumeUsageOrAiQuota() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    JsonNode before = http.get("/v1/me", owner.token(), HttpStatus.OK);
    JsonNode card = next(owner, "RANDOM");
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "NOT_REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    JsonNode after = http.get("/v1/me", owner.token(), HttpStatus.OK);
    assertThat(after.get("used")).isEqualTo(before.get("used"));
    Integer reservations =
        jdbc.queryForObject(
            "select count(*) from ai_quota_reservations where owner_id = ?",
            Integer.class,
            owner.id());
    assertThat(reservations).isZero();
  }

  private JsonNode next(AiHttpSupport.Account owner, String mode) throws Exception {
    return next(owner, mode, UUID.randomUUID());
  }

  private JsonNode next(AiHttpSupport.Account owner, String mode, UUID requestId) throws Exception {
    return http.post(
        "/v1/learning/flashcards/next",
        Map.of("requestId", requestId, "mode", mode),
        owner.token(),
        HttpStatus.OK);
  }

  private void add(AiHttpSupport.Account owner, String word) throws Exception {
    http.post(
        "/v1/words", VocabularyFixtures.payload(word, "anlam"), owner.token(), HttpStatus.CREATED);
  }
}
