package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.learning.dto.request.AssessmentRequest;
import life.awordlater.learning.dto.request.NextFlashcardRequest;
import life.awordlater.learning.service.FlashcardService;
import life.awordlater.learning.service.LearningAssessmentService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.word.VocabularyFixtures;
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
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class LearningRestartIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    http = new AiHttpSupport(rest, mapper, jdbc, port);
  }

  @Test
  void secondContextResumesCycleAndKeepsAssessmentIdempotent() throws Exception {
    AiHttpSupport.Account owner = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    http.post(
        "/v1/words", VocabularyFixtures.payload("beta", "b"), owner.token(), HttpStatus.CREATED);
    JsonNode first =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/" + first.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    http.put(
        "/v1/words/" + first.get("wordId").asText() + "/learned",
        Map.of("learned", true),
        owner.token(),
        HttpStatus.OK);
    try (ConfigurableApplicationContext second = secondInstance()) {
      FlashcardService flashcards = second.getBean(FlashcardService.class);
      LearningAssessmentService assessments = second.getBean(LearningAssessmentService.class);
      AccountPrincipal principal = new AccountPrincipal(owner.id(), ZoneOffset.UTC);
      var next = flashcards.next(principal, new NextFlashcardRequest(UUID.randomUUID(), "RANDOM"));
      assertThat(next.status()).isEqualTo("DELIVERED");
      assertThat(next.wordId().toString()).isNotEqualTo(first.get("wordId").asText());
      var replay =
          assessments.assess(
              principal,
              UUID.fromString(first.get("interactionId").asText()),
              new AssessmentRequest("REMEMBERED"));
      assertThat(replay.rememberedCount()).isEqualTo(1);
    }
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where owner_id = ?", Integer.class, owner.id());
    assertThat(history).isEqualTo(1);
    Integer learned =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ? and learned_at is not null",
            Integer.class,
            owner.id());
    assertThat(learned).isEqualTo(1);
    Integer scheduled =
        jdbc.queryForObject(
            "select count(*) from learning_progress where owner_id = ? and next_review_at is not null",
            Integer.class,
            owner.id());
    assertThat(scheduled).isEqualTo(1);
  }

  @Test
  void secondContextContinuesTheSameSpacedRoundWithoutRepeatingASkippedCard() throws Exception {
    AiHttpSupport.Account owner = http.register();
    life.awordlater.usage.MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    http.post(
        "/v1/words", VocabularyFixtures.payload("beta", "b"), owner.token(), HttpStatus.CREATED);
    JsonNode first =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    try (ConfigurableApplicationContext second = secondInstance()) {
      FlashcardService flashcards = second.getBean(FlashcardService.class);
      var next =
          flashcards.next(
              new AccountPrincipal(owner.id(), ZoneOffset.UTC),
              new NextFlashcardRequest(UUID.randomUUID(), "SPACED_REPETITION"));
      assertThat(next.status()).isEqualTo("DELIVERED");
      assertThat(next.wordId().toString()).isNotEqualTo(first.get("wordId").asText());
    }
  }

  @Test
  void secondContextKeepsRetryRecycleMembershipAndOutstandingInteraction() throws Exception {
    AiHttpSupport.Account owner = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    http.post(
        "/v1/words", VocabularyFixtures.payload("beta", "b"), owner.token(), HttpStatus.CREATED);
    JsonNode first =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/" + first.get("interactionId").asText() + "/assessment",
        Map.of("result", "NOT_REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    JsonNode outstanding =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    UUID recycled = UUID.fromString(first.get("wordId").asText());
    http.exchange(
        "/v1/words/" + recycled,
        org.springframework.http.HttpMethod.DELETE,
        null,
        owner.token(),
        HttpStatus.NO_CONTENT);
    try (ConfigurableApplicationContext second = secondInstance()) {
      FlashcardService flashcards = second.getBean(FlashcardService.class);
      LearningAssessmentService assessments = second.getBean(LearningAssessmentService.class);
      AccountPrincipal principal = new AccountPrincipal(owner.id(), ZoneOffset.UTC);
      var replay =
          assessments.assess(
              principal,
              UUID.fromString(outstanding.get("interactionId").asText()),
              new AssessmentRequest("REMEMBERED"));
      assertThat(replay.rememberedCount()).isEqualTo(1);
      var again =
          assessments.assess(
              principal,
              UUID.fromString(outstanding.get("interactionId").asText()),
              new AssessmentRequest("REMEMBERED"));
      assertThat(again.rememberedCount()).isEqualTo(1);
      var next = flashcards.next(principal, new NextFlashcardRequest(UUID.randomUUID(), "RANDOM"));
      if ("DELIVERED".equals(next.status())) {
        assertThat(next.wordId()).isNotEqualTo(recycled);
      }
    }
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where owner_id = ?", Integer.class, owner.id());
    assertThat(history).isEqualTo(2);
    Integer retry =
        jdbc.queryForObject(
            """
            select count(*) from learning_progress
            where word_id = ? and last_outcome = 'NOT_REMEMBERED' and next_review_at is not null
            """,
            Integer.class,
            UUID.fromString(first.get("wordId").asText()));
    assertThat(retry).isEqualTo(1);
  }

  private ConfigurableApplicationContext secondInstance() {
    return new SpringApplicationBuilder(AwordlaterApplication.class)
        .profiles("test")
        .run(
            "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
            "--spring.datasource.username=" + POSTGRES.getUsername(),
            "--spring.datasource.password=" + POSTGRES.getPassword(),
            "--awordlater.payment.mock.enabled=true",
            "--server.port=0");
  }
}
