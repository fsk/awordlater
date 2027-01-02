package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.ZoneOffset;
import java.util.UUID;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.learning.dto.request.AssessmentRequest;
import life.awordlater.learning.dto.request.LearnedStateRequest;
import life.awordlater.learning.dto.request.NextFlashcardRequest;
import life.awordlater.learning.service.FlashcardService;
import life.awordlater.learning.service.LearnedWordService;
import life.awordlater.learning.service.LearningAssessmentService;
import life.awordlater.learning.service.ObjectiveOutcomeService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.word.VocabularyFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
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
class LearningRollbackIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired LearningAssessmentService assessments;
  @Autowired FlashcardService flashcards;
  @Autowired LearnedWordService learnedWords;
  @Autowired ObjectiveOutcomeService outcomes;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    http = new AiHttpSupport(rest, mapper, jdbc, port);
    jdbc.execute("drop trigger if exists learning_history_fail on learning_history");
    jdbc.execute("drop function if exists learning_history_fail()");
    jdbc.execute("drop trigger if exists learning_progress_fail on learning_progress");
    jdbc.execute("drop function if exists learning_progress_fail()");
    jdbc.execute("drop trigger if exists learning_interaction_fail on learning_interactions");
    jdbc.execute("drop function if exists learning_interaction_fail()");
    jdbc.execute("drop trigger if exists words_learned_fail on words");
    jdbc.execute("drop function if exists words_learned_fail()");
    jdbc.execute("drop trigger if exists learning_objective_fail on learning_objective_days");
    jdbc.execute("drop function if exists learning_objective_fail()");
    jdbc.execute("drop trigger if exists learning_reactivation_fail on learning_progress");
    jdbc.execute("drop function if exists learning_reactivation_fail()");
  }

  @Test
  void historyInsertFailureRollsBackAssessment() throws Exception {
    AiHttpSupport.Account owner = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    var card =
        flashcards.next(
            new AccountPrincipal(owner.id(), ZoneOffset.UTC),
            new NextFlashcardRequest(UUID.randomUUID(), "RANDOM"));
    jdbc.execute(
        """
        create function learning_history_fail() returns trigger as $$
        begin
          raise exception 'forced history failure';
        end;
        $$ language plpgsql
        """);
    jdbc.execute(
        """
        create trigger learning_history_fail
        before insert on learning_history
        for each row execute function learning_history_fail()
        """);
    assertThatThrownBy(
            () ->
                assessments.assess(
                    new AccountPrincipal(owner.id(), ZoneOffset.UTC),
                    card.interactionId(),
                    new AssessmentRequest("REMEMBERED")))
        .isInstanceOf(RuntimeException.class);
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where owner_id = ?", Integer.class, owner.id());
    Integer progress =
        jdbc.queryForObject(
            "select count(*) from learning_progress where owner_id = ?", Integer.class, owner.id());
    String assessment =
        jdbc.queryForObject(
            "select assessment from learning_interactions where id = ?",
            String.class,
            card.interactionId());
    assertThat(history).isZero();
    assertThat(progress).isZero();
    assertThat(assessment).isNull();
    Integer words =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ?", Integer.class, owner.id());
    assertThat(words).isEqualTo(1);
  }

  @Test
  void progressFailureRollsBackAssessmentAndHistory() throws Exception {
    AiHttpSupport.Account owner = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    var card =
        flashcards.next(
            new AccountPrincipal(owner.id(), ZoneOffset.UTC),
            new NextFlashcardRequest(UUID.randomUUID(), "RANDOM"));
    jdbc.execute("drop trigger if exists learning_progress_fail on learning_progress");
    jdbc.execute("drop function if exists learning_progress_fail()");
    jdbc.execute(
        """
        create function learning_progress_fail() returns trigger as $$
        begin
          raise exception 'forced progress failure';
        end;
        $$ language plpgsql
        """);
    jdbc.execute(
        """
        create trigger learning_progress_fail
        before insert or update on learning_progress
        for each row execute function learning_progress_fail()
        """);
    assertThatThrownBy(
            () ->
                assessments.assess(
                    new AccountPrincipal(owner.id(), ZoneOffset.UTC),
                    card.interactionId(),
                    new AssessmentRequest("REMEMBERED")))
        .isInstanceOf(RuntimeException.class);
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where owner_id = ?", Integer.class, owner.id());
    Integer progress =
        jdbc.queryForObject(
            "select count(*) from learning_progress where owner_id = ?", Integer.class, owner.id());
    String assessment =
        jdbc.queryForObject(
            "select assessment from learning_interactions where id = ?",
            String.class,
            card.interactionId());
    assertThat(history).isZero();
    assertThat(progress).isZero();
    assertThat(assessment).isNull();
  }

  @Test
  void interactionInsertFailureRollsBackSelection() throws Exception {
    AiHttpSupport.Account owner = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    jdbc.execute("drop trigger if exists learning_interaction_fail on learning_interactions");
    jdbc.execute("drop function if exists learning_interaction_fail()");
    jdbc.execute(
        """
        create function learning_interaction_fail() returns trigger as $$
        begin
          raise exception 'forced interaction failure';
        end;
        $$ language plpgsql
        """);
    jdbc.execute(
        """
        create trigger learning_interaction_fail
        before insert on learning_interactions
        for each row execute function learning_interaction_fail()
        """);
    assertThatThrownBy(
            () ->
                flashcards.next(
                    new AccountPrincipal(owner.id(), ZoneOffset.UTC),
                    new NextFlashcardRequest(UUID.randomUUID(), "RANDOM")))
        .isInstanceOf(RuntimeException.class);
    Integer interactions =
        jdbc.queryForObject(
            "select count(*) from learning_interactions where owner_id = ?",
            Integer.class,
            owner.id());
    Integer selected =
        jdbc.queryForObject(
            """
            select count(*) from learning_study_round_words
            where owner_id = ? and selected_at is not null
            """,
            Integer.class,
            owner.id());
    assertThat(interactions).isZero();
    assertThat(selected).isZero();
  }

  @Test
  void learnedStateFailureRollsBackTheLearnedFlag() throws Exception {
    AiHttpSupport.Account owner = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    jdbc.execute("drop trigger if exists words_learned_fail on words");
    jdbc.execute("drop function if exists words_learned_fail()");
    jdbc.execute(
        """
        create function words_learned_fail() returns trigger as $$
        begin
          if new.learned_at is not null then
            raise exception 'forced learned failure';
          end if;
          return new;
        end;
        $$ language plpgsql
        """);
    jdbc.execute(
        """
        create trigger words_learned_fail
        before update on words
        for each row execute function words_learned_fail()
        """);
    assertThatThrownBy(
            () ->
                learnedWords.update(
                    new AccountPrincipal(owner.id(), ZoneOffset.UTC),
                    wordId,
                    new LearnedStateRequest(true)))
        .isInstanceOf(RuntimeException.class);
    Integer flagged =
        jdbc.queryForObject(
            "select count(*) from words where id = ? and learned_at is not null",
            Integer.class,
            wordId);
    assertThat(flagged).isZero();
  }

  @Test
  void reactivationFailureRollsBackLearnedRemoval() throws Exception {
    AiHttpSupport.Account owner = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    learnedWords.update(
        new AccountPrincipal(owner.id(), ZoneOffset.UTC), wordId, new LearnedStateRequest(true));
    jdbc.execute(
        """
        create function learning_reactivation_fail() returns trigger as $$
        begin
          if new.reactivation_pending = true then
            raise exception 'forced reactivation failure';
          end if;
          return new;
        end;
        $$ language plpgsql
        """);
    jdbc.execute(
        """
        create trigger learning_reactivation_fail
        before insert or update on learning_progress
        for each row execute function learning_reactivation_fail()
        """);
    assertThatThrownBy(
            () ->
                learnedWords.update(
                    new AccountPrincipal(owner.id(), ZoneOffset.UTC),
                    wordId,
                    new LearnedStateRequest(false)))
        .isInstanceOf(RuntimeException.class);
    Integer learned =
        jdbc.queryForObject(
            "select count(*) from words where id = ? and learned_at is not null",
            Integer.class,
            wordId);
    Integer pending =
        jdbc.queryForObject(
            "select count(*) from learning_progress where word_id = ? and reactivation_pending = true",
            Integer.class,
            wordId);
    Boolean retentionActive =
        jdbc.queryForObject(
            "select active from learning_retention where word_id = ?", Boolean.class, wordId);
    assertThat(learned).isEqualTo(1);
    assertThat(pending).isZero();
    assertThat(retentionActive).isTrue();
  }

  @Test
  void objectiveDayFailureRollsBackSuggestionState() throws Exception {
    AiHttpSupport.Account owner = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
    jdbc.execute(
        """
        create function learning_objective_fail() returns trigger as $$
        begin
          raise exception 'forced objective failure';
        end;
        $$ language plpgsql
        """);
    jdbc.execute(
        """
        create trigger learning_objective_fail
        before insert on learning_objective_days
        for each row execute function learning_objective_fail()
        """);
    assertThatThrownBy(() -> outcomes.recordCorrect(owner.id(), wordId, "TEST", UUID.randomUUID()))
        .isInstanceOf(RuntimeException.class);
    Integer days =
        jdbc.queryForObject(
            "select count(*) from learning_objective_days where owner_id = ?",
            Integer.class,
            owner.id());
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where owner_id = ?", Integer.class, owner.id());
    assertThat(days).isZero();
    assertThat(history).isZero();
  }
}
