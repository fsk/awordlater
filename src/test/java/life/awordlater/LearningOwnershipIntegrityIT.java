package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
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
class LearningOwnershipIntegrityIT {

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
  void historyRejectsADifferentOwnerForTheSameInteraction() throws Exception {
    AiHttpSupport.Account first = premium();
    AiHttpSupport.Account second = premium();
    add(first, "alpha");
    add(second, "beta");
    JsonNode card =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            first.token(),
            HttpStatus.OK);
    UUID secondWord =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, second.id());
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into learning_history(
                    id, owner_id, word_id, interaction_id, mode, outcome, outcome_source,
                    occurred_at, local_date)
                values (?, ?, ?, ?, 'RANDOM', 'REMEMBERED', 'SELF_ASSESSMENT', now(), current_date)
                """,
                UUID.randomUUID(),
                second.id(),
                secondWord,
                UUID.fromString(card.get("interactionId").asText())),
        "23503");
  }

  @Test
  void objectiveHistoryMayOmitTheInteraction() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    jdbc.update(
        """
        insert into learning_history(
            id, owner_id, word_id, interaction_id, mode, outcome, outcome_source,
            occurred_at, local_date)
        values (?, ?, ?, null, 'OBJECTIVE', 'OBJECTIVE_CORRECT', 'OBJECTIVE', now(), current_date)
        """,
        UUID.randomUUID(),
        owner.id(),
        wordId);
    Integer rows =
        jdbc.queryForObject(
            "select count(*) from learning_history where word_id = ? and interaction_id is null",
            Integer.class,
            wordId);
    assertThat(rows).isEqualTo(1);
  }

  @Test
  void interactionDeletionNullsOnlyTheHistoryInteractionId() throws Exception {
    AiHttpSupport.Account owner = premium();
    add(owner, "alpha");
    JsonNode card =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token(),
        HttpStatus.OK);
    jdbc.update(
        "delete from learning_interactions where id = ?",
        UUID.fromString(card.get("interactionId").asText()));
    Map<String, Object> history =
        jdbc.queryForMap(
            "select owner_id, word_id, interaction_id from learning_history where owner_id = ?",
            owner.id());
    assertThat(history.get("owner_id")).isEqualTo(owner.id());
    assertThat(history.get("word_id").toString()).isEqualTo(card.get("wordId").asText());
    assertThat(history.get("interaction_id")).isNull();
  }

  @Test
  void retentionAndEligibilityRowsRejectCrossAccountWords() throws Exception {
    AiHttpSupport.Account first = premium();
    AiHttpSupport.Account second = premium();
    add(first, "alpha");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, first.id());
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into learning_retention(
                    word_id, owner_id, retention_stage, next_retention_at, retention_algorithm_version,
                    active, created_at, updated_at, version)
                values (?, ?, 0, now(), '1', true, now(), now(), 0)
                """,
                wordId,
                second.id()),
        "23503");
    Integer state =
        jdbc.queryForObject(
            "select count(*) from word_eligibility_state where owner_id = ?",
            Integer.class,
            first.id());
    assertThat(state).isEqualTo(1);
  }

  @Test
  void progressAndRoundRowsRejectADifferentOwnerForTheSameWord() throws Exception {
    AiHttpSupport.Account first = premium();
    AiHttpSupport.Account second = premium();
    add(first, "alpha");
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, first.id());
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into learning_progress(
                    word_id, owner_id, recall_level, remembered_count, not_remembered_count,
                    last_studied_at, last_outcome, next_review_at, algorithm_version,
                    scheduled_kind, reactivation_pending, created_at, updated_at, version)
                values (?, ?, 1, 1, 0, now(), 'REMEMBERED', now(), '1', 'REVIEW', false, now(), now(), 0)
                """,
                wordId,
                second.id()),
        "23503");
    UUID roundId = UUID.randomUUID();
    jdbc.update(
        """
        insert into learning_study_rounds(
            owner_id, mode, round_id, started_at, synced_at, synced_eligibility_revision)
        values (?, 'RANDOM', ?, now(), now(), 0)
        """,
        second.id(),
        roundId);
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into learning_study_round_words(
                    round_id, owner_id, word_id, selection_key, selected_at)
                values (?, ?, ?, 1, null)
                """,
                roundId,
                second.id(),
                wordId),
        "23503");
  }

  private void assertConstraint(Runnable action, String sqlState) {
    assertThatThrownBy(action::run)
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(
            error -> {
              Throwable cause = error;
              while (cause.getCause() != null) {
                cause = cause.getCause();
              }
              assertThat(cause).isInstanceOf(SQLException.class);
              assertThat(((SQLException) cause).getSQLState()).isEqualTo(sqlState);
            });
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
}
