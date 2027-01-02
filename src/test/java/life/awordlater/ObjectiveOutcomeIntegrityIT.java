package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.learning.service.ObjectiveOutcomeService;
import life.awordlater.shared.exception.BusinessException;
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
class ObjectiveOutcomeIntegrityIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired ObjectiveOutcomeService outcomes;
  @Autowired MutableClockConfiguration.MutableClock clock;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    http = new AiHttpSupport(rest, mapper, jdbc, port);
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
  }

  @Test
  void fiveDistinctLocalDaysSuggestWithoutAssigningLearned() throws Exception {
    AiHttpSupport.Account owner = http.register("Europe/Istanbul");
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    for (int day = 0; day < 5; day++) {
      clock.setInstant(Instant.parse("2026-01-15T12:00:00Z").plusSeconds(day * 86_400L));
      assertThat(outcomes.recordCorrect(owner.id(), wordId, "TEST", UUID.randomUUID())).isTrue();
    }
    JsonNode progress = http.get("/v1/learning/progress/" + wordId, owner.token(), HttpStatus.OK);
    assertThat(progress.get("learnedSuggested").asBoolean()).isTrue();
    assertThat(progress.get("learned").asBoolean()).isFalse();
    Integer days =
        jdbc.queryForObject(
            "select count(*) from learning_objective_days where word_id = ?",
            Integer.class,
            wordId);
    assertThat(days).isEqualTo(5);
  }

  @Test
  void multipleCorrectOutcomesOnOneDayInsertASingleDay() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    assertThat(outcomes.recordCorrect(owner.id(), wordId, "TEST", UUID.randomUUID())).isTrue();
    assertThat(outcomes.recordCorrect(owner.id(), wordId, "TEST", UUID.randomUUID())).isFalse();
    Integer days =
        jdbc.queryForObject(
            "select count(*) from learning_objective_days where word_id = ?",
            Integer.class,
            wordId);
    Integer sources =
        jdbc.queryForObject(
            "select count(*) from learning_objective_sources where word_id = ?",
            Integer.class,
            wordId);
    assertThat(days).isEqualTo(1);
    assertThat(sources).isEqualTo(2);
  }

  @Test
  void differentSourceIdentityOnTheSameDayDoesNotCreateASecondDay() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    UUID first = UUID.randomUUID();
    assertThat(outcomes.recordCorrect(owner.id(), wordId, "QUIZ", first)).isTrue();
    assertThat(outcomes.recordCorrect(owner.id(), wordId, "QUIZ", first)).isFalse();
    assertThat(outcomes.recordCorrect(owner.id(), wordId, "DRILL", UUID.randomUUID())).isFalse();
    Integer days =
        jdbc.queryForObject(
            "select count(*) from learning_objective_days where word_id = ?",
            Integer.class,
            wordId);
    assertThat(days).isEqualTo(1);
  }

  @Test
  void lockedLanguagePairAndReactivatedVocabularyFollowAccessRules() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    http.post(
        "/v1/words",
        Map.of(
            "word",
            "abandon",
            "sourceLanguage",
            "en",
            "targetLanguage",
            "tr",
            "meanings",
            java.util.List.of(Map.of("meaning", "terk"))),
        owner.token(),
        HttpStatus.CREATED);
    http.post(
        "/v1/words",
        Map.of(
            "word",
            "Haus",
            "sourceLanguage",
            "de",
            "targetLanguage",
            "fr",
            "meanings",
            java.util.List.of(Map.of("meaning", "ev"))),
        owner.token(),
        HttpStatus.CREATED);
    UUID english =
        jdbc.queryForObject(
            "select id from words where owner_id = ? and word = 'abandon'", UUID.class, owner.id());
    UUID german =
        jdbc.queryForObject(
            "select id from words where owner_id = ? and word = 'Haus'", UUID.class, owner.id());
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
    assertThatThrownBy(() -> outcomes.recordCorrect(owner.id(), english, "TEST", UUID.randomUUID()))
        .isInstanceOf(BusinessException.class);
    http.post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token(),
        HttpStatus.NO_CONTENT);
    assertThat(outcomes.recordCorrect(owner.id(), english, "TEST", UUID.randomUUID())).isTrue();
    assertThatThrownBy(() -> outcomes.recordCorrect(owner.id(), german, "TEST", UUID.randomUUID()))
        .isInstanceOf(BusinessException.class);
    http.put(
        "/v1/words/" + english + "/learned", Map.of("learned", true), owner.token(), HttpStatus.OK);
    http.put(
        "/v1/words/" + english + "/learned",
        Map.of("learned", false),
        owner.token(),
        HttpStatus.OK);
    clock.setInstant(clock.instant().plusSeconds(86_400L));
    assertThat(outcomes.recordCorrect(owner.id(), english, "TEST", UUID.randomUUID())).isTrue();
  }

  @Test
  void localMidnightAndDstUseTheAccountCalendar() throws Exception {
    AiHttpSupport.Account istanbul = http.register("Europe/Istanbul");
    add(istanbul, "alpha");
    UUID istanbulWord = wordId(istanbul);
    clock.setInstant(Instant.parse("2026-01-15T20:30:00Z"));
    assertThat(outcomes.recordCorrect(istanbul.id(), istanbulWord, "TEST", UUID.randomUUID()))
        .isTrue();
    LocalDate istanbulDay =
        jdbc.queryForObject(
            "select local_date from learning_objective_days where word_id = ?",
            LocalDate.class,
            istanbulWord);
    assertThat(istanbulDay).isEqualTo(LocalDate.of(2026, 1, 15));
    clock.setInstant(Instant.parse("2026-01-15T21:30:00Z"));
    assertThat(outcomes.recordCorrect(istanbul.id(), istanbulWord, "TEST", UUID.randomUUID()))
        .isTrue();
    Integer istanbulDays =
        jdbc.queryForObject(
            "select count(*) from learning_objective_days where word_id = ?",
            Integer.class,
            istanbulWord);
    assertThat(istanbulDays).isEqualTo(2);

    AiHttpSupport.Account berlin = http.register("Europe/Berlin");
    add(berlin, "beta");
    UUID berlinWord = wordId(berlin);
    clock.setInstant(Instant.parse("2026-03-29T00:30:00Z"));
    assertThat(outcomes.recordCorrect(berlin.id(), berlinWord, "TEST", UUID.randomUUID())).isTrue();
    LocalDate berlinDay =
        jdbc.queryForObject(
            "select local_date from learning_objective_days where word_id = ?",
            LocalDate.class,
            berlinWord);
    assertThat(berlinDay)
        .isEqualTo(clock.instant().atZone(ZoneId.of("Europe/Berlin")).toLocalDate());
  }

  @Test
  void concurrentOutcomeRecordingInsertsOneDay() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    CountDownLatch start = new CountDownLatch(1);
    try (var pool = Executors.newFixedThreadPool(8)) {
      Future<Boolean>[] results = new Future[8];
      for (int i = 0; i < results.length; i++) {
        UUID source = UUID.randomUUID();
        results[i] =
            pool.submit(
                () -> {
                  start.await();
                  return outcomes.recordCorrect(owner.id(), wordId, "TEST", source);
                });
      }
      start.countDown();
      int inserted = 0;
      for (Future<Boolean> result : results) {
        if (Boolean.TRUE.equals(result.get())) {
          inserted++;
        }
      }
      assertThat(inserted).isEqualTo(1);
    }
    Integer days =
        jdbc.queryForObject(
            "select count(*) from learning_objective_days where word_id = ?",
            Integer.class,
            wordId);
    assertThat(days).isEqualTo(1);
  }

  @Test
  void restartReplayKeepsTheOriginalObjectiveDay() throws Exception {
    AiHttpSupport.Account owner = http.register();
    add(owner, "alpha");
    UUID wordId = wordId(owner);
    UUID source = UUID.randomUUID();
    assertThat(outcomes.recordCorrect(owner.id(), wordId, "TEST", source)).isTrue();
    assertThat(outcomes.recordCorrect(owner.id(), wordId, "TEST", source)).isFalse();
    Integer history =
        jdbc.queryForObject(
            "select count(*) from learning_history where word_id = ? and outcome = 'OBJECTIVE_CORRECT'",
            Integer.class,
            wordId);
    assertThat(history).isEqualTo(1);
  }

  private UUID wordId(AiHttpSupport.Account owner) {
    return jdbc.queryForObject("select id from words where owner_id = ?", UUID.class, owner.id());
  }

  private void add(AiHttpSupport.Account owner, String word) throws Exception {
    http.post(
        "/v1/words", VocabularyFixtures.payload(word, "anlam"), owner.token(), HttpStatus.CREATED);
  }
}
