package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.learning.dto.request.NextFlashcardRequest;
import life.awordlater.learning.service.FlashcardService;
import life.awordlater.learning.service.ObjectiveOutcomeService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.MembershipFixtures;
import life.awordlater.word.VocabularyFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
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
class LearningHardeningIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired FlashcardService flashcards;
  @Autowired ObjectiveOutcomeService outcomes;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    http = new AiHttpSupport(rest, mapper, jdbc, port);
  }

  @Test
  void spacedNavigationWithoutAssessmentDoesNotRepeatBeforeRoundExhaustion() throws Exception {
    AiHttpSupport.Account owner = premium();
    insertWords(owner.id(), 500);
    AccountPrincipal principal = new AccountPrincipal(owner.id(), java.time.ZoneOffset.UTC);
    Set<UUID> selected = new HashSet<>();
    for (int i = 0; i < 500; i++) {
      var card =
          flashcards.next(
              principal, new NextFlashcardRequest(UUID.randomUUID(), "SPACED_REPETITION"));
      assertThat(card.status()).isEqualTo("DELIVERED");
      assertThat(selected.add(card.wordId())).isTrue();
    }
    assertThat(selected).hasSize(500);
  }

  @Test
  void oneEligibleSpacedWordRemainsUsableAndEmptyVocabularyIsSafe() throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode empty = next(owner, "SPACED_REPETITION");
    assertThat(empty.get("status").asText()).isIn("EMPTY", "NO_DUE");
    add(owner, "solo");
    JsonNode first = next(owner, "SPACED_REPETITION");
    JsonNode second = next(owner, "SPACED_REPETITION");
    assertThat(first.get("word").asText()).isEqualTo("solo");
    assertThat(second.get("word").asText()).isEqualTo("solo");
    assertThat(second.get("interactionId").asText())
        .isNotEqualTo(first.get("interactionId").asText());
  }

  @Test
  void sameSpacedRequestIdReplaysWithoutConsumingAnotherSlot() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    add(owner, "beta");
    UUID requestId = UUID.randomUUID();
    JsonNode first =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", requestId, "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    JsonNode replay =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", requestId, "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(replay.get("interactionId").asText()).isEqualTo(first.get("interactionId").asText());
    JsonNode second = next(owner, "SPACED_REPETITION");
    assertThat(second.get("wordId").asText()).isNotEqualTo(first.get("wordId").asText());
  }

  @Test
  void skippedSpacedCardDoesNotReappearWhileUnshownCardsRemain() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    add(owner, "beta");
    JsonNode first = next(owner, "SPACED_REPETITION");
    JsonNode second = next(owner, "SPACED_REPETITION");
    assertThat(second.get("wordId").asText()).isNotEqualTo(first.get("wordId").asText());
  }

  @Test
  void mixedAssessedAndSkippedCardsDoNotRepeatUnshownWords() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    add(owner, "beta");
    add(owner, "gamma");
    add(owner, "delta");
    JsonNode skipped = next(owner, "SPACED_REPETITION");
    JsonNode assessed = next(owner, "SPACED_REPETITION");
    http.post(
        "/v1/learning/flashcards/" + assessed.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    JsonNode third = next(owner, "SPACED_REPETITION");
    JsonNode fourth = next(owner, "SPACED_REPETITION");
    Set<String> shown = new HashSet<>();
    shown.add(skipped.get("wordId").asText());
    shown.add(assessed.get("wordId").asText());
    assertThat(shown.add(third.get("wordId").asText())).isTrue();
    assertThat(shown.add(fourth.get("wordId").asText())).isTrue();
    assertThat(shown).hasSize(4);
  }

  @Test
  void learnedWordLeavesTheCurrentSpacedRound() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    add(owner, "beta");
    add(owner, "gamma");
    JsonNode first = next(owner, "SPACED_REPETITION");
    UUID learned =
        jdbc.queryForObject(
            "select id from words where owner_id = ? and id <> ? order by word limit 1",
            UUID.class,
            owner.id(),
            UUID.fromString(first.get("wordId").asText()));
    http.put(
        "/v1/words/" + learned + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    JsonNode second = next(owner, "SPACED_REPETITION");
    JsonNode third = next(owner, "SPACED_REPETITION");
    assertThat(second.get("wordId").asText()).isNotEqualTo(learned.toString());
    if ("DELIVERED".equals(third.get("status").asText())) {
      assertThat(third.get("wordId").asText()).isNotEqualTo(learned.toString());
    }
  }

  @Test
  void assessmentReplayKeepsTheOriginalSnapshot() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    add(owner, "beta");
    JsonNode first = next(owner, "RANDOM");
    JsonNode assessed =
        http.post(
            "/v1/learning/flashcards/" + first.get("interactionId").asText() + "/assessment",
            Map.of("result", "REMEMBERED"),
            owner.token(),
            HttpStatus.OK);
    assertThat(assessed.get("rememberedCount").asInt()).isEqualTo(1);
    JsonNode second = next(owner, "RANDOM");
    http.post(
        "/v1/learning/flashcards/" + second.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    JsonNode replay =
        http.post(
            "/v1/learning/flashcards/" + first.get("interactionId").asText() + "/assessment",
            Map.of("result", "REMEMBERED"),
            owner.token(),
            HttpStatus.OK);
    assertThat(replay.get("rememberedCount").asInt()).isEqualTo(1);
  }

  @Test
  void assessmentReplayKeepsTheOriginalResultAfterALaterFailure() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    add(owner, "beta");
    JsonNode first = next(owner, "RANDOM");
    http.post(
        "/v1/learning/flashcards/" + first.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    JsonNode second = next(owner, "RANDOM");
    http.post(
        "/v1/learning/flashcards/" + second.get("interactionId").asText() + "/assessment",
        Map.of("result", "NOT_REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    JsonNode replay =
        http.post(
            "/v1/learning/flashcards/" + first.get("interactionId").asText() + "/assessment",
            Map.of("result", "REMEMBERED"),
            owner.token(),
            HttpStatus.OK);
    assertThat(replay.get("rememberedCount").asInt()).isEqualTo(1);
    assertThat(replay.get("notRememberedCount").asInt()).isZero();
  }

  @Test
  void editedContentRejectsUnassessedInteraction() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    JsonNode card = next(owner, "RANDOM");
    http.exchange(
        "/v1/words/" + card.get("wordId").asText(),
        HttpMethod.PUT,
        VocabularyFixtures.update("alpha", "yeni"),
        owner.token(),
        HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.CONFLICT);
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where owner_id = ?", Integer.class, owner.id());
    assertThat(history).isZero();
  }

  @Test
  void synonymAndWordEditsRejectUnassessedInteractions() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    JsonNode card = next(owner, "RANDOM");
    JsonNode word =
        http.get("/v1/words/" + card.get("wordId").asText(), owner.token(), HttpStatus.OK);
    String senseId = word.get("meanings").get(0).get("id").asText();
    http.exchange(
        "/v1/words/" + card.get("wordId").asText(),
        org.springframework.http.HttpMethod.PUT,
        Map.of(
            "word",
            "alpha",
            "sourceLanguage",
            "en",
            "targetLanguage",
            "tr",
            "meanings",
            List.of(
                Map.of(
                    "id",
                    senseId,
                    "meaning",
                    "anlam",
                    "sourceSynonyms",
                    List.of("synonym"),
                    "targetSynonyms",
                    List.of(),
                    "sourceAntonyms",
                    List.of(),
                    "targetAntonyms",
                    List.of(),
                    "examples",
                    List.of()))),
        owner.token(),
        HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.CONFLICT);
    JsonNode renamed = next(owner, "RANDOM");
    http.exchange(
        "/v1/words/" + renamed.get("wordId").asText(),
        org.springframework.http.HttpMethod.PUT,
        VocabularyFixtures.update("renamed", "anlam"),
        owner.token(),
        HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/" + renamed.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.CONFLICT);
  }

  @Test
  void successfulAssessmentReplaySurvivesLaterEdit() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    JsonNode card = next(owner, "RANDOM");
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    http.exchange(
        "/v1/words/" + card.get("wordId").asText(),
        HttpMethod.PUT,
        VocabularyFixtures.update("alpha", "yeni"),
        owner.token(),
        HttpStatus.OK);
    JsonNode replay =
        http.post(
            "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
            Map.of("result", "REMEMBERED"),
            owner.token(),
            HttpStatus.OK);
    assertThat(replay.get("rememberedCount").asInt()).isEqualTo(1);
  }

  @Test
  void earlyRememberedDoesNotClearFailedRetryPriority() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    add(owner, "beta");
    JsonNode spaced = next(owner, "SPACED_REPETITION");
    http.post(
        "/v1/learning/flashcards/" + spaced.get("interactionId").asText() + "/assessment",
        Map.of("result", "NOT_REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    JsonNode random = next(owner, "RANDOM");
    if (random.get("wordId").asText().equals(spaced.get("wordId").asText())) {
      http.post(
          "/v1/learning/flashcards/" + random.get("interactionId").asText() + "/assessment",
          Map.of("result", "REMEMBERED"),
          owner.token(),
          HttpStatus.OK);
    }
    String kind =
        jdbc.queryForObject(
            "select scheduled_kind from learning_progress where word_id = ?",
            String.class,
            UUID.fromString(spaced.get("wordId").asText()));
    assertThat(kind).isEqualTo("FAILED_RETRY");
  }

  @Test
  void overdueReviewsAreNotStarvedByNewVocabulary() throws Exception {
    AiHttpSupport.Account owner = premium();
    insertWords(owner.id(), 60);
    List<UUID> scheduled =
        jdbc.query(
            "select id from words where owner_id = ? order by word",
            (rs, row) -> UUID.fromString(rs.getString(1)),
            owner.id());
    for (int i = 0; i < 10; i++) {
      insertProgress(owner.id(), scheduled.get(i), "FAILED_RETRY", "NOT_REMEMBERED");
    }
    for (int i = 10; i < 60; i++) {
      insertProgress(owner.id(), scheduled.get(i), "REVIEW", "REMEMBERED");
    }
    insertWords(owner.id(), 2_000, 60);
    AccountPrincipal principal = new AccountPrincipal(owner.id(), java.time.ZoneOffset.UTC);
    Set<String> reasons = new HashSet<>();
    for (int i = 0; i < 90; i++) {
      var card =
          flashcards.next(
              principal, new NextFlashcardRequest(UUID.randomUUID(), "SPACED_REPETITION"));
      String reason =
          jdbc.queryForObject(
              """
              select case
                when w.learned_at is not null then 'RETENTION'
                when p.scheduled_kind = 'FAILED_RETRY' then 'FAILED_RETRY'
                when p.word_id is null then 'NEW_WORD'
                else 'DUE_REVIEW'
              end
              from words w
              left join learning_progress p on p.word_id = w.id
              where w.id = ?
              """,
              String.class,
              card.wordId());
      reasons.add(reason);
    }
    assertThat(reasons).contains("FAILED_RETRY", "DUE_REVIEW", "NEW_WORD");
  }

  @Test
  void compositeOwnershipRejectsCrossAccountLearningRows() throws Exception {
    AiHttpSupport.Account first = http.register();
    AiHttpSupport.Account second = http.register();
    add(first, "alpha");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, first.id());
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into learning_progress(
                        word_id, owner_id, recall_level, remembered_count, not_remembered_count,
                        algorithm_version, created_at, updated_at, version)
                    values (?, ?, 0, 0, 0, '1', now(), now(), 0)
                    """,
                    wordId,
                    second.id()))
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(
            error -> {
              Throwable cause = error;
              while (cause.getCause() != null) {
                cause = cause.getCause();
              }
              assertThat(cause).isInstanceOf(SQLException.class);
              assertThat(((SQLException) cause).getSQLState()).isEqualTo("23503");
              assertThat(cause.getMessage()).contains("fk_learning_progress_owner_word");
            });
    Integer remaining =
        jdbc.queryForObject(
            "select count(*) from words where id = ? and owner_id = ?",
            Integer.class,
            wordId,
            first.id());
    assertThat(remaining).isEqualTo(1);
  }

  @Test
  void objectiveOutcomeUsesAccountTimezoneAndRejectsRecycledWords() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    assertThat(outcomes.recordCorrect(owner.id(), wordId, "TEST", UUID.randomUUID())).isTrue();
    http.exchange(
        "/v1/words/" + wordId, HttpMethod.DELETE, null, owner.token(), HttpStatus.NO_CONTENT);
    assertThatThrownBy(() -> outcomes.recordCorrect(owner.id(), wordId, "TEST", UUID.randomUUID()))
        .isInstanceOf(life.awordlater.shared.exception.BusinessException.class);
  }

  @Test
  void objectiveSourceReplayDoesNotInsertASecondDay() throws Exception {
    AiHttpSupport.Account owner = http.register("Europe/Istanbul");
    add(owner, "alpha");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    UUID sourceId = UUID.randomUUID();
    assertThat(outcomes.recordCorrect(owner.id(), wordId, "TEST", sourceId)).isTrue();
    assertThat(outcomes.recordCorrect(owner.id(), wordId, "TEST", sourceId)).isFalse();
    Integer days =
        jdbc.queryForObject(
            "select count(*) from learning_objective_days where word_id = ?",
            Integer.class,
            wordId);
    assertThat(days).isEqualTo(1);
    LocalDate stored =
        jdbc.queryForObject(
            "select local_date from learning_objective_days where word_id = ?",
            LocalDate.class,
            wordId);
    assertThat(stored).isEqualTo(LocalDate.now(ZoneId.of("Europe/Istanbul")));
    AiHttpSupport.Account other = http.register();
    assertThatThrownBy(() -> outcomes.recordCorrect(other.id(), wordId, "TEST", UUID.randomUUID()))
        .isInstanceOf(life.awordlater.shared.exception.BusinessException.class);
  }

  @Test
  void historyStoresSchedulingAlgorithmVersion() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    JsonNode card = next(owner, "RANDOM");
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    String version =
        jdbc.queryForObject(
            "select scheduling_algorithm_version from learning_history where owner_id = ?",
            String.class,
            owner.id());
    assertThat(version).isEqualTo("1");
  }

  private AiHttpSupport.Account premium() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    return owner;
  }

  private JsonNode next(AiHttpSupport.Account owner, String mode) throws Exception {
    return http.post(
        "/v1/learning/flashcards/next",
        Map.of("requestId", UUID.randomUUID(), "mode", mode),
        owner.token(),
        HttpStatus.OK);
  }

  private void add(AiHttpSupport.Account owner, String word) throws Exception {
    http.post(
        "/v1/words", VocabularyFixtures.payload(word, "anlam"), owner.token(), HttpStatus.CREATED);
  }

  private void insertWords(UUID ownerId, int size) {
    insertWords(ownerId, size, 0);
  }

  private void insertWords(UUID ownerId, int size, int offset) {
    List<Object[]> words = new ArrayList<>();
    List<Object[]> senses = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      UUID wordId = UUID.randomUUID();
      String word = "h" + offset + "x" + i;
      words.add(new Object[] {wordId, ownerId, word, word});
      senses.add(new Object[] {UUID.randomUUID(), wordId, "m" + i});
    }
    jdbc.batchUpdate(
        """
        insert into words(
            id, owner_id, word, normalized_word, source_language, target_language,
            created_at, updated_at, version, content_revision, eligibility_changed_at,
            eligibility_revision)
        values (?, ?, ?, ?, 'en', 'tr', now(), now(), 0, 0, now(), 1)
        """,
        words);
    jdbc.batchUpdate(
        "insert into word_senses(id, word_id, meaning, position) values (?, ?, ?, 0)", senses);
    jdbc.update(
        """
        insert into word_eligibility_state(owner_id, revision)
        values (?, 1)
        on conflict (owner_id) do update
          set revision = word_eligibility_state.revision + 1
        """,
        ownerId);
  }

  private void insertProgress(UUID ownerId, UUID wordId, String kind, String outcome) {
    jdbc.update(
        """
        insert into learning_progress(
            word_id, owner_id, recall_level, remembered_count, not_remembered_count,
            last_studied_at, last_outcome, next_review_at, algorithm_version,
            created_at, updated_at, version, scheduled_kind)
        values (?, ?, ?, ?, ?, now(), ?, now() - interval '2 days', '1', now(), now(), 0, ?)
        """,
        wordId,
        ownerId,
        "FAILED_RETRY".equals(kind) ? 0 : 1,
        "REMEMBERED".equals(outcome) ? 1 : 0,
        "NOT_REMEMBERED".equals(outcome) ? 1 : 0,
        outcome,
        kind);
  }
}
