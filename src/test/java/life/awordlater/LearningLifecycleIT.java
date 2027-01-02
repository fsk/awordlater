package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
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
import org.springframework.dao.DataIntegrityViolationException;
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
class LearningLifecycleIT {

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
  void skippedCardRollsOverWhenOnlyFutureReviewsRemain() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    add(owner, "beta");
    add(owner, "gamma");
    JsonNode first = next(owner, "SPACED_REPETITION");
    assess(owner, first, "REMEMBERED");
    JsonNode second = next(owner, "SPACED_REPETITION");
    assess(owner, second, "REMEMBERED");
    JsonNode third = next(owner, "SPACED_REPETITION");
    assess(owner, third, "REMEMBERED");
    jdbc.update(
        """
        update learning_progress
        set next_review_at = now() + interval '2 days', scheduled_kind = 'REVIEW'
        where owner_id = ? and word_id <> ?
        """,
        owner.id(),
        UUID.fromString(first.get("wordId").asText()));
    jdbc.update(
        """
        update learning_progress
        set next_review_at = now() - interval '1 minute', scheduled_kind = 'REVIEW'
        where owner_id = ? and word_id = ?
        """,
        owner.id(),
        UUID.fromString(first.get("wordId").asText()));
    JsonNode due = next(owner, "SPACED_REPETITION");
    assertThat(due.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(due.get("wordId").asText()).isEqualTo(first.get("wordId").asText());
    JsonNode skipped = next(owner, "SPACED_REPETITION");
    assertThat(skipped.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(skipped.get("wordId").asText()).isEqualTo(first.get("wordId").asText());
  }

  @Test
  void futureReviewsDoNotBlockRolloverOfASkippedDueCard() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "due");
    add(owner, "later");
    add(owner, "laterb");
    JsonNode due = next(owner, "SPACED_REPETITION");
    JsonNode later = next(owner, "SPACED_REPETITION");
    JsonNode laterb = next(owner, "SPACED_REPETITION");
    assess(owner, due, "NOT_REMEMBERED");
    assess(owner, later, "REMEMBERED");
    assess(owner, laterb, "REMEMBERED");
    jdbc.update(
        "update learning_progress set next_review_at = now() - interval '1 minute' where word_id = ?",
        UUID.fromString(due.get("wordId").asText()));
    JsonNode retry = next(owner, "SPACED_REPETITION");
    assertThat(retry.get("wordId").asText()).isEqualTo(due.get("wordId").asText());
    JsonNode afterSkip = next(owner, "SPACED_REPETITION");
    assertThat(afterSkip.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(afterSkip.get("wordId").asText()).isEqualTo(due.get("wordId").asText());
  }

  @Test
  void newWordsReturnNullNextReviewAt() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "fresh");
    JsonNode card = next(owner, "SPACED_REPETITION");
    assertThat(card.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(card.get("nextReviewAt").isNull()).isTrue();
  }

  @Test
  void spacedReplayPreservesDeliveredNextReviewAt() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    JsonNode first = next(owner, "SPACED_REPETITION");
    assess(owner, first, "REMEMBERED");
    jdbc.update(
        "update learning_progress set next_review_at = now() - interval '1 minute' where owner_id = ?",
        owner.id());
    UUID requestId = UUID.randomUUID();
    JsonNode due =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", requestId, "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(due.get("nextReviewAt").isNull()).isFalse();
    JsonNode replay =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", requestId, "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(replay.get("interactionId").asText()).isEqualTo(due.get("interactionId").asText());
    assertThat(replay.get("nextReviewAt").asText()).isEqualTo(due.get("nextReviewAt").asText());
    assertThat(replay.get("wordId").asText()).isEqualTo(due.get("wordId").asText());
  }

  @Test
  void reactivatedLearnedWordRequiresAMemoryCheck() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "memory");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    Boolean pending =
        jdbc.queryForObject(
            "select reactivation_pending from learning_progress where word_id = ?",
            Boolean.class,
            wordId);
    assertThat(pending).isTrue();
    JsonNode card = next(owner, "SPACED_REPETITION");
    assertThat(card.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(card.get("wordId").asText()).isEqualTo(wordId.toString());
    JsonNode assessed = assess(owner, card, "REMEMBERED");
    assertThat(assessed.get("rememberedCount").asInt()).isEqualTo(1);
    Integer level =
        jdbc.queryForObject(
            "select recall_level from learning_progress where word_id = ?", Integer.class, wordId);
    assertThat(level).isEqualTo(1);
    Boolean cleared =
        jdbc.queryForObject(
            "select reactivation_pending from learning_progress where word_id = ?",
            Boolean.class,
            wordId);
    assertThat(cleared).isFalse();
  }

  @Test
  void reactivationSuccessPreservesLevelFive() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "level");
    JsonNode card = next(owner, "SPACED_REPETITION");
    assess(owner, card, "REMEMBERED");
    UUID wordId = UUID.fromString(card.get("wordId").asText());
    jdbc.update("update learning_progress set recall_level = 5 where word_id = ?", wordId);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    JsonNode reactivation = next(owner, "SPACED_REPETITION");
    assess(owner, reactivation, "REMEMBERED");
    Integer level =
        jdbc.queryForObject(
            "select recall_level from learning_progress where word_id = ?", Integer.class, wordId);
    assertThat(level).isEqualTo(5);
  }

  @Test
  void reactivationFailureResetsLevelAndKeepsHistory() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "fail");
    JsonNode card = next(owner, "SPACED_REPETITION");
    assess(owner, card, "REMEMBERED");
    UUID wordId = UUID.fromString(card.get("wordId").asText());
    jdbc.update("update learning_progress set recall_level = 5 where word_id = ?", wordId);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    JsonNode reactivation = next(owner, "SPACED_REPETITION");
    assess(owner, reactivation, "NOT_REMEMBERED");
    Map<String, Object> row =
        jdbc.queryForMap(
            "select recall_level, remembered_count, not_remembered_count, scheduled_kind from learning_progress where word_id = ?",
            wordId);
    assertThat(row.get("recall_level")).isEqualTo(0);
    assertThat(row.get("remembered_count")).isEqualTo(1);
    assertThat(row.get("not_remembered_count")).isEqualTo(1);
    assertThat(row.get("scheduled_kind")).isEqualTo("FAILED_RETRY");
  }

  @Test
  void reactivationSkipKeepsTheCheckPending() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "skip");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    next(owner, "SPACED_REPETITION");
    JsonNode again = next(owner, "SPACED_REPETITION");
    assertThat(again.get("wordId").asText()).isEqualTo(wordId.toString());
    Boolean pending =
        jdbc.queryForObject(
            "select reactivation_pending from learning_progress where word_id = ?",
            Boolean.class,
            wordId);
    assertThat(pending).isTrue();
  }

  @Test
  void ordinaryUnlearnDoesNotCreateAReactivationCheck() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "plain");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    Integer progress =
        jdbc.queryForObject(
            "select count(*) from learning_progress where word_id = ?", Integer.class, wordId);
    assertThat(progress).isZero();
  }

  @Test
  void outstandingStandardCardIsRejectedAfterLearnedTransition() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "stale");
    JsonNode card = next(owner, "SPACED_REPETITION");
    UUID wordId = UUID.fromString(card.get("wordId").asText());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.CONFLICT);
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where word_id = ?", Integer.class, wordId);
    assertThat(history).isZero();
  }

  @Test
  void learnedThenUnlearnedStillRejectsTheOriginalOutstandingCard() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "cycle");
    JsonNode card = next(owner, "SPACED_REPETITION");
    UUID wordId = UUID.fromString(card.get("wordId").asText());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.CONFLICT);
  }

  @Test
  void historyCannotReferenceADifferentWordThanItsInteraction() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "one");
    add(owner, "two");
    JsonNode card = next(owner, "RANDOM");
    UUID other =
        jdbc.queryForObject(
            "select id from words where owner_id = ? and id <> ?",
            UUID.class,
            owner.id(),
            UUID.fromString(card.get("wordId").asText()));
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into learning_history(
                        id, owner_id, word_id, interaction_id, mode, outcome, outcome_source,
                        occurred_at, local_date)
                    values (?, ?, ?, ?, 'RANDOM', 'REMEMBERED', 'SELF_ASSESSMENT', now(), current_date)
                    """,
                    UUID.randomUUID(),
                    owner.id(),
                    other,
                    UUID.fromString(card.get("interactionId").asText())))
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(
            error -> {
              SQLException sql = (SQLException) error.getCause();
              assertThat(sql.getSQLState()).isEqualTo("23503");
              assertThat(sql.getMessage()).contains("fk_learning_history_owner_word_interaction");
            });
  }

  @Test
  void educationalEditsRejectOutstandingAssessments() throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode created =
        http.post(
            "/v1/words",
            VocabularyFixtures.payload("editme", "anlam"),
            owner.token(),
            HttpStatus.CREATED);
    JsonNode card = next(owner, "SPACED_REPETITION");
    http.put(
        "/v1/words/" + created.get("id").asText(),
        VocabularyFixtures.update("editme", "yeni"),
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
  void antonymExampleAndTranslationEditsAdvanceRevision() throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode created =
        http.post(
            "/v1/words",
            Map.of(
                "word",
                "rich",
                "sourceLanguage",
                "en",
                "targetLanguage",
                "tr",
                "meanings",
                java.util.List.of(
                    Map.of(
                        "meaning",
                        "zengin",
                        "synonyms",
                        java.util.List.of(),
                        "antonyms",
                        java.util.List.of("poor"),
                        "examples",
                        java.util.List.of(
                            Map.of(
                                "sentence", "A rich meal.", "translation", "Zengin bir yemek."))))),
            owner.token(),
            HttpStatus.CREATED);
    long before =
        jdbc.queryForObject(
            "select content_revision from words where id = ?",
            Long.class,
            UUID.fromString(created.get("id").asText()));
    JsonNode card = next(owner, "RANDOM");
    http.put(
        "/v1/words/" + created.get("id").asText(),
        Map.of(
            "word",
            "rich",
            "sourceLanguage",
            "en",
            "targetLanguage",
            "tr",
            "meanings",
            java.util.List.of(
                Map.of(
                    "meaning",
                    "zengin",
                    "synonyms",
                    java.util.List.of(),
                    "antonyms",
                    java.util.List.of("poor", "needy"),
                    "examples",
                    java.util.List.of(
                        Map.of(
                            "sentence",
                            "A richer meal.",
                            "translation",
                            "Daha zengin bir yemek."))))),
        owner.token(),
        HttpStatus.OK);
    long after =
        jdbc.queryForObject(
            "select content_revision from words where id = ?",
            Long.class,
            UUID.fromString(created.get("id").asText()));
    assertThat(after).isGreaterThan(before);
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.CONFLICT);
  }

  @Test
  void completedAssessmentReplaySurvivesALaterEdit() throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode created =
        http.post(
            "/v1/words",
            VocabularyFixtures.payload("keep", "anlam"),
            owner.token(),
            HttpStatus.CREATED);
    JsonNode card = next(owner, "RANDOM");
    JsonNode assessed = assess(owner, card, "REMEMBERED");
    http.put(
        "/v1/words/" + created.get("id").asText(),
        VocabularyFixtures.update("keep", "yeni"),
        owner.token(),
        HttpStatus.OK);
    JsonNode replay =
        http.post(
            "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
            Map.of("result", "REMEMBERED"),
            owner.token(),
            HttpStatus.OK);
    assertThat(replay.get("rememberedCount").asInt())
        .isEqualTo(assessed.get("rememberedCount").asInt());
  }

  @Test
  void onlyFutureReviewsReturnNoDueWithoutRebuildingTheRound() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "later");
    JsonNode first = next(owner, "SPACED_REPETITION");
    assess(owner, first, "REMEMBERED");
    JsonNode noDue = next(owner, "SPACED_REPETITION");
    assertThat(noDue.get("status").asText()).isEqualTo("NO_DUE");
    UUID roundId =
        jdbc.queryForObject(
            "select round_id from learning_study_rounds where owner_id = ? and mode = 'SPACED_REPETITION'",
            UUID.class,
            owner.id());
    JsonNode again = next(owner, "SPACED_REPETITION");
    assertThat(again.get("status").asText()).isEqualTo("NO_DUE");
    UUID sameRound =
        jdbc.queryForObject(
            "select round_id from learning_study_rounds where owner_id = ? and mode = 'SPACED_REPETITION'",
            UUID.class,
            owner.id());
    assertThat(sameRound).isEqualTo(roundId);
  }

  @Test
  void reactivationDeliveryKeepsNextReviewAtNull() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "pending");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    UUID requestId = UUID.randomUUID();
    JsonNode card =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", requestId, "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(card.get("nextReviewAt").isNull()).isTrue();
    JsonNode replay =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", requestId, "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(replay.get("nextReviewAt").isNull()).isTrue();
    assertThat(replay.get("interactionId").asText()).isEqualTo(card.get("interactionId").asText());
  }

  @Test
  void replayAfterContentEditIsRejectedWhileCompletedAssessmentReplayRemains() throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode created =
        http.post(
            "/v1/words",
            VocabularyFixtures.payload("replay", "anlam"),
            owner.token(),
            HttpStatus.CREATED);
    UUID requestId = UUID.randomUUID();
    JsonNode card =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", requestId, "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    http.put(
        "/v1/words/" + created.get("id").asText(),
        VocabularyFixtures.update("replay", "yeni"),
        owner.token(),
        HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/next",
        Map.of("requestId", requestId, "mode", "RANDOM"),
        owner.token(),
        HttpStatus.CONFLICT);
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
  void recycledAndRestoredWordCanBeReactivated() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "recycle");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.exchange(
        "/v1/words/" + wordId,
        org.springframework.http.HttpMethod.DELETE,
        null,
        owner.token(),
        HttpStatus.NO_CONTENT);
    http.post("/v1/words/" + wordId + "/restore", Map.of(), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    JsonNode card = next(owner, "SPACED_REPETITION");
    assertThat(card.get("wordId").asText()).isEqualTo(wordId.toString());
  }

  @Test
  void idempotentUnlearnDoesNotAdvanceLearningRevisionTwice() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "idem");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    Long first =
        jdbc.queryForObject("select learning_revision from words where id = ?", Long.class, wordId);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    Long second =
        jdbc.queryForObject("select learning_revision from words where id = ?", Long.class, wordId);
    assertThat(second).isEqualTo(first);
  }

  @Test
  void dueRetentionCardIsSelectedWhenFutureReviewsRemain() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "retain");
    add(owner, "future");
    UUID retain =
        jdbc.queryForObject(
            "select id from words where owner_id = ? and word = 'retain'", UUID.class, owner.id());
    JsonNode future = next(owner, "SPACED_REPETITION");
    if (future.get("wordId").asText().equals(retain.toString())) {
      future = next(owner, "SPACED_REPETITION");
    }
    assess(owner, future, "REMEMBERED");
    http.put(
        "/v1/words/" + retain + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    jdbc.update(
        "update learning_retention set next_retention_at = now() - interval '1 minute' where word_id = ?",
        retain);
    JsonNode card = next(owner, "SPACED_REPETITION");
    assertThat(card.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(card.get("wordId").asText()).isEqualTo(retain.toString());
    assertThat(card.get("purpose").asText()).isEqualTo("RETENTION");
  }

  @Test
  void earlyRememberedPracticeKeepsFailedRetrySchedule() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "retry");
    JsonNode card = next(owner, "RANDOM");
    assess(owner, card, "NOT_REMEMBERED");
    UUID wordId = UUID.fromString(card.get("wordId").asText());
    Instant retryAt =
        jdbc.queryForObject(
            "select next_review_at from learning_progress where word_id = ?",
            Instant.class,
            wordId);
    JsonNode early = next(owner, "RANDOM");
    assess(owner, early, "REMEMBERED");
    Map<String, Object> row =
        jdbc.queryForMap(
            "select scheduled_kind, next_review_at, recall_level from learning_progress where word_id = ?",
            wordId);
    assertThat(row.get("scheduled_kind")).isEqualTo("FAILED_RETRY");
    assertThat(((java.sql.Timestamp) row.get("next_review_at")).toInstant()).isEqualTo(retryAt);
    assertThat(row.get("recall_level")).isEqualTo(0);
  }

  @Test
  void onlySkippedDueCardsRollOverAndBecomeSelectableAgain() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "solo");
    JsonNode first = next(owner, "SPACED_REPETITION");
    JsonNode again = next(owner, "SPACED_REPETITION");
    assertThat(again.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(again.get("wordId").asText()).isEqualTo(first.get("wordId").asText());
    assertThat(again.get("interactionId").asText())
        .isNotEqualTo(first.get("interactionId").asText());
  }

  @Test
  void pendingReactivationAloneIsCurrentlySelectable() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "pending");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    JsonNode card = next(owner, "SPACED_REPETITION");
    assertThat(card.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(card.get("wordId").asText()).isEqualTo(wordId.toString());
    assertThat(card.get("nextReviewAt").isNull()).isTrue();
  }

  @Test
  void exactDueTimeBoundaryIsSelectable() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "boundary");
    JsonNode first = next(owner, "SPACED_REPETITION");
    assess(owner, first, "REMEMBERED");
    jdbc.update(
        "update learning_progress set next_review_at = now(), scheduled_kind = 'REVIEW' where owner_id = ?",
        owner.id());
    JsonNode due = next(owner, "SPACED_REPETITION");
    assertThat(due.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(due.get("wordId").asText()).isEqualTo(first.get("wordId").asText());
  }

  @Test
  void cardBecomingDueDuringAnExistingRoundIsSelected() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "later");
    add(owner, "fresh");
    JsonNode first = next(owner, "SPACED_REPETITION");
    JsonNode second = next(owner, "SPACED_REPETITION");
    JsonNode later = first.get("word").asText().equals("later") ? first : second;
    JsonNode fresh = later == first ? second : first;
    assess(owner, later, "REMEMBERED");
    assess(owner, fresh, "REMEMBERED");
    jdbc.update(
        """
        update learning_progress
        set next_review_at = now() + interval '2 days', scheduled_kind = 'REVIEW'
        where word_id = ?
        """,
        UUID.fromString(later.get("wordId").asText()));
    jdbc.update(
        """
        update learning_progress
        set next_review_at = now() + interval '2 days', scheduled_kind = 'REVIEW'
        where word_id = ?
        """,
        UUID.fromString(fresh.get("wordId").asText()));
    JsonNode noDue = next(owner, "SPACED_REPETITION");
    assertThat(noDue.get("status").asText()).isEqualTo("NO_DUE");
    jdbc.update(
        "update learning_progress set next_review_at = now() - interval '1 second' where word_id = ?",
        UUID.fromString(later.get("wordId").asText()));
    JsonNode due = next(owner, "SPACED_REPETITION");
    assertThat(due.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(due.get("wordId").asText()).isEqualTo(later.get("wordId").asText());
  }

  @Test
  void newVocabularyJoinsAnExhaustedRound() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "only");
    JsonNode first = next(owner, "SPACED_REPETITION");
    assess(owner, first, "REMEMBERED");
    JsonNode noDue = next(owner, "SPACED_REPETITION");
    assertThat(noDue.get("status").asText()).isEqualTo("NO_DUE");
    add(owner, "added");
    JsonNode added = next(owner, "SPACED_REPETITION");
    assertThat(added.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(added.get("word").asText()).isEqualTo("added");
    assertThat(added.get("nextReviewAt").isNull()).isTrue();
  }

  @Test
  void retentionCardIsRejectedAfterManualUnlearn() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "retain");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    jdbc.update(
        "update learning_retention set next_retention_at = now() - interval '1 minute' where word_id = ?",
        wordId);
    JsonNode card = next(owner, "SPACED_REPETITION");
    assertThat(card.get("purpose").asText()).isEqualTo("RETENTION");
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.CONFLICT);
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where word_id = ?", Integer.class, wordId);
    assertThat(history).isZero();
  }

  @Test
  void replayAfterPremiumDowngradeHidesNextReviewAt() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    JsonNode first = next(owner, "SPACED_REPETITION");
    assess(owner, first, "REMEMBERED");
    jdbc.update(
        "update learning_progress set next_review_at = now() - interval '1 minute' where owner_id = ?",
        owner.id());
    UUID requestId = UUID.randomUUID();
    JsonNode due =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", requestId, "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    assertThat(due.get("nextReviewAt").isNull()).isFalse();
    jdbc.update(
        """
        update subscriptions
        set status = 'EXPIRED', auto_renew_enabled = false, expires_at = now() - interval '1 day'
        where owner_id = ?
        """,
        owner.id());
    jdbc.update(
        """
        update subscription_transactions
        set coverage_end_at = now() - interval '1 day'
        where owner_id = ?
        """,
        owner.id());
    JsonNode replay =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", requestId, "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.FORBIDDEN);
    assertThat(replay).isNotNull();
  }

  @Test
  void freeUsersReceiveReactivatedWordsThroughRandomStudy() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "free");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    JsonNode card = next(owner, "RANDOM");
    assertThat(card.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(card.get("wordId").asText()).isEqualTo(wordId.toString());
    assertThat(card.get("nextReviewAt").isNull()).isTrue();
  }

  @Test
  void metadataOnlyEditDoesNotAdvanceContentRevision() throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode created =
        http.post(
            "/v1/words",
            VocabularyFixtures.payload("meta", "anlam"),
            owner.token(),
            HttpStatus.CREATED);
    long before =
        jdbc.queryForObject(
            "select content_revision from words where id = ?",
            Long.class,
            UUID.fromString(created.get("id").asText()));
    http.put(
        "/v1/words/" + created.get("id").asText(),
        VocabularyFixtures.update("meta", "anlam"),
        owner.token(),
        HttpStatus.OK);
    long after =
        jdbc.queryForObject(
            "select content_revision from words where id = ?",
            Long.class,
            UUID.fromString(created.get("id").asText()));
    assertThat(after).isEqualTo(before);
  }

  @Test
  void restoringPreviousEducationalTextStillRejectsTheOutstandingCard() throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode created =
        http.post(
            "/v1/words",
            VocabularyFixtures.payload("restore", "anlam"),
            owner.token(),
            HttpStatus.CREATED);
    JsonNode card = next(owner, "RANDOM");
    http.put(
        "/v1/words/" + created.get("id").asText(),
        VocabularyFixtures.update("restore", "yeni"),
        owner.token(),
        HttpStatus.OK);
    http.put(
        "/v1/words/" + created.get("id").asText(),
        VocabularyFixtures.update("restore", "anlam"),
        owner.token(),
        HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.CONFLICT);
  }

  @Test
  void earlyForgottenPracticeKeepsFailedRetrySchedule() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "retry");
    JsonNode card = next(owner, "RANDOM");
    assess(owner, card, "NOT_REMEMBERED");
    UUID wordId = UUID.fromString(card.get("wordId").asText());
    Instant retryAt =
        jdbc.queryForObject(
            "select next_review_at from learning_progress where word_id = ?",
            Instant.class,
            wordId);
    JsonNode early = next(owner, "RANDOM");
    assess(owner, early, "NOT_REMEMBERED");
    Map<String, Object> row =
        jdbc.queryForMap(
            "select scheduled_kind, next_review_at, recall_level, not_remembered_count from learning_progress where word_id = ?",
            wordId);
    assertThat(row.get("scheduled_kind")).isEqualTo("FAILED_RETRY");
    assertThat(((java.sql.Timestamp) row.get("next_review_at")).toInstant())
        .isAfterOrEqualTo(retryAt);
    assertThat(row.get("recall_level")).isEqualTo(0);
    assertThat(row.get("not_remembered_count")).isEqualTo(2);
  }

  @Test
  void earlyRememberedAfterSuccessKeepsTheScheduledReview() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "early");
    JsonNode card = next(owner, "SPACED_REPETITION");
    assess(owner, card, "REMEMBERED");
    UUID wordId = UUID.fromString(card.get("wordId").asText());
    Map<String, Object> before =
        jdbc.queryForMap(
            "select recall_level, scheduled_kind, next_review_at, remembered_count from learning_progress where word_id = ?",
            wordId);
    JsonNode early = next(owner, "RANDOM");
    assess(owner, early, "REMEMBERED");
    Map<String, Object> after =
        jdbc.queryForMap(
            "select recall_level, scheduled_kind, next_review_at, remembered_count from learning_progress where word_id = ?",
            wordId);
    assertThat(after.get("recall_level")).isEqualTo(before.get("recall_level"));
    assertThat(after.get("scheduled_kind")).isEqualTo("REVIEW");
    assertThat(((java.sql.Timestamp) after.get("next_review_at")).toInstant())
        .isEqualTo(((java.sql.Timestamp) before.get("next_review_at")).toInstant());
    assertThat(after.get("remembered_count")).isEqualTo(2);
  }

  @Test
  void earlyForgottenAfterSuccessSchedulesAFailedRetry() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "drop");
    JsonNode card = next(owner, "SPACED_REPETITION");
    assess(owner, card, "REMEMBERED");
    UUID wordId = UUID.fromString(card.get("wordId").asText());
    JsonNode early = next(owner, "RANDOM");
    Instant before = Instant.now();
    assess(owner, early, "NOT_REMEMBERED");
    Map<String, Object> after =
        jdbc.queryForMap(
            "select recall_level, scheduled_kind, next_review_at, not_remembered_count from learning_progress where word_id = ?",
            wordId);
    assertThat(after.get("recall_level")).isEqualTo(0);
    assertThat(after.get("scheduled_kind")).isEqualTo("FAILED_RETRY");
    assertThat(((java.sql.Timestamp) after.get("next_review_at")).toInstant())
        .isAfterOrEqualTo(before.plusSeconds(9 * 60));
    assertThat(after.get("not_remembered_count")).isEqualTo(1);
  }

  @Test
  void reviewBecomesSelectableAtTheExactNextReviewBoundary() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "bound");
    JsonNode card = next(owner, "SPACED_REPETITION");
    assess(owner, card, "REMEMBERED");
    jdbc.update(
        "update learning_progress set next_review_at = now() + interval '1 hour' where owner_id = ?",
        owner.id());
    JsonNode before = next(owner, "SPACED_REPETITION");
    assertThat(before.get("status").asText()).isEqualTo("NO_DUE");
    jdbc.update(
        "update learning_progress set next_review_at = now() where owner_id = ?", owner.id());
    JsonNode due = next(owner, "SPACED_REPETITION");
    assertThat(due.get("status").asText()).isEqualTo("DELIVERED");
    jdbc.update(
        "update learning_progress set next_review_at = now() - interval '1 second' where owner_id = ?",
        owner.id());
    JsonNode after = next(owner, "SPACED_REPETITION");
    assertThat(after.get("status").asText()).isEqualTo("DELIVERED");
  }

  @Test
  void repeatedEarlyPracticeKeepsTheFailedRetryUntilItIsDue() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "again");
    JsonNode card = next(owner, "RANDOM");
    assess(owner, card, "NOT_REMEMBERED");
    UUID wordId = UUID.fromString(card.get("wordId").asText());
    Instant retryAt =
        jdbc.queryForObject(
            "select next_review_at from learning_progress where word_id = ?",
            Instant.class,
            wordId);
    assess(owner, next(owner, "RANDOM"), "REMEMBERED");
    assess(owner, next(owner, "RANDOM"), "REMEMBERED");
    Map<String, Object> row =
        jdbc.queryForMap(
            "select scheduled_kind, next_review_at, recall_level from learning_progress where word_id = ?",
            wordId);
    assertThat(row.get("scheduled_kind")).isEqualTo("FAILED_RETRY");
    assertThat(((java.sql.Timestamp) row.get("next_review_at")).toInstant()).isEqualTo(retryAt);
    assertThat(row.get("recall_level")).isEqualTo(0);
  }

  @Test
  void earlyRandomPracticeLeavesTheFailedRetryForSpacedSelection() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "priority");
    JsonNode card = next(owner, "SPACED_REPETITION");
    assess(owner, card, "NOT_REMEMBERED");
    assess(owner, next(owner, "RANDOM"), "REMEMBERED");
    jdbc.update(
        "update learning_progress set next_review_at = now() - interval '1 second' where owner_id = ?",
        owner.id());
    JsonNode due = next(owner, "SPACED_REPETITION");
    assertThat(due.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(due.get("wordId").asText()).isEqualTo(card.get("wordId").asText());
    assertThat(due.get("purpose").asText()).isEqualTo("STANDARD");
  }

  @Test
  void earlyPracticeDuringPendingReactivationKeepsTheCheck() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "react");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", false), owner.token(), HttpStatus.OK);
    JsonNode card = next(owner, "RANDOM");
    assess(owner, card, "REMEMBERED");
    Boolean pending =
        jdbc.queryForObject(
            "select reactivation_pending from learning_progress where word_id = ?",
            Boolean.class,
            wordId);
    assertThat(pending).isFalse();
    Integer level =
        jdbc.queryForObject(
            "select recall_level from learning_progress where word_id = ?", Integer.class, wordId);
    assertThat(level).isEqualTo(1);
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

  private JsonNode assess(AiHttpSupport.Account owner, JsonNode card, String result)
      throws Exception {
    return http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", result),
        owner.token(),
        HttpStatus.OK);
  }

  private void add(AiHttpSupport.Account owner, String word) throws Exception {
    http.post(
        "/v1/words", VocabularyFixtures.payload(word, "anlam"), owner.token(), HttpStatus.CREATED);
  }
}
