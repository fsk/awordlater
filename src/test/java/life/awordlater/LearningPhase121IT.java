package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.device.DeviceAuthFixtures;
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
class LearningPhase121IT {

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
  void restoreAndReactivationReturnWordsToTheEligiblePool() throws Exception {
    Session owner = register();
    add(owner, "alpha");
    add(owner, "beta");
    UUID alpha = wordId(owner, "alpha");
    http.exchange(
        "/v1/words/" + alpha, HttpMethod.DELETE, null, owner.token, HttpStatus.NO_CONTENT);
    JsonNode remaining = next(owner, "RANDOM");
    assertThat(remaining.get("word").asText()).isEqualTo("beta");
    http.post("/v1/words/" + alpha + "/restore", Map.of(), owner.token, HttpStatus.OK);
    Set<String> rest = new HashSet<>();
    rest.add(next(owner, "RANDOM").get("word").asText());
    rest.add(remaining.get("word").asText());
    JsonNode extra = next(owner, "RANDOM");
    if ("DELIVERED".equals(extra.get("status").asText())) {
      rest.add(extra.get("word").asText());
    }
    assertThat(rest).contains("alpha");
    http.put(
        "/v1/words/" + alpha + "/learned", Map.of("learned", true), owner.token, HttpStatus.OK);
    http.put(
        "/v1/words/" + alpha + "/learned", Map.of("learned", false), owner.token, HttpStatus.OK);
    JsonNode listed = http.get("/v1/words?learned=false", owner.token, HttpStatus.OK);
    assertThat(listed.get("items")).hasSize(2);
  }

  @Test
  void logoutAndLoginPreserveTheAccountRandomCycle() throws Exception {
    Session owner = register();
    add(owner, "alpha");
    add(owner, "beta");
    add(owner, "gamma");
    JsonNode first = next(owner, "RANDOM");
    http.exchange("/v1/logout", HttpMethod.POST, null, owner.token, HttpStatus.NO_CONTENT);
    JsonNode login =
        http.post(
            "/v1/login",
            DeviceAuthFixtures.login(
                owner.email, owner.password, owner.installationId, owner.credential),
            null,
            HttpStatus.OK);
    owner = owner.withToken(login.get("token").asText());
    Set<String> cycle = new HashSet<>();
    cycle.add(first.get("word").asText());
    cycle.add(next(owner, "RANDOM").get("word").asText());
    cycle.add(next(owner, "RANDOM").get("word").asText());
    assertThat(cycle).containsExactlyInAnyOrder("alpha", "beta", "gamma");
  }

  @Test
  void multipleEntryTypesRemainEligible() throws Exception {
    Session owner = register();
    addTyped(owner, "give up", "PHRASAL_VERB");
    addTyped(owner, "break the ice", "IDIOM");
    addTyped(owner, "as soon as", "EXPRESSION");
    Set<String> selected = new HashSet<>();
    selected.add(next(owner, "RANDOM").get("entryType").asText());
    selected.add(next(owner, "RANDOM").get("entryType").asText());
    selected.add(next(owner, "RANDOM").get("entryType").asText());
    assertThat(selected).containsExactlyInAnyOrder("PHRASAL_VERB", "IDIOM", "EXPRESSION");
  }

  @Test
  void lockedLanguagePairsAreExcludedUntilRetained() throws Exception {
    Session owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    addPair(owner, "abandon", "en", "tr");
    addPair(owner, "Haus", "de", "fr");
    expirePremium(owner.id);
    JsonNode pending = next(owner, "RANDOM");
    assertThat(pending.get("status").asText()).isEqualTo("EMPTY");
    assertThat(pending.get("reason").asText()).isEqualTo("LANGUAGE_SELECTION_REQUIRED");
    http.post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.NO_CONTENT);
    JsonNode card = next(owner, "RANDOM");
    assertThat(card.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(card.get("word").asText()).isEqualTo("abandon");
    JsonNode again = next(owner, "RANDOM");
    assertThat(again.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(again.get("word").asText()).isEqualTo("abandon");
  }

  @Test
  void spacedRepetitionPrefersFailedRetryThenNewWordsAndHonorsNoDue() throws Exception {
    Session owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    add(owner, "alpha");
    add(owner, "beta");
    JsonNode first = next(owner, "SPACED_REPETITION");
    http.post(
        "/v1/learning/flashcards/" + first.get("interactionId").asText() + "/assessment",
        Map.of("result", "NOT_REMEMBERED"),
        owner.token,
        HttpStatus.OK);
    JsonNode second = next(owner, "SPACED_REPETITION");
    assertThat(second.get("status").asText()).isEqualTo("DELIVERED");
    assertThat(second.get("wordId").asText()).isNotEqualTo(first.get("wordId").asText());
    http.post(
        "/v1/learning/flashcards/" + second.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token,
        HttpStatus.OK);
    jdbc.update(
        "update learning_progress set next_review_at = now() - interval '1 second' where word_id = ?",
        UUID.fromString(first.get("wordId").asText()));
    JsonNode retry = next(owner, "SPACED_REPETITION");
    assertThat(retry.get("wordId").asText()).isEqualTo(first.get("wordId").asText());
    http.post(
        "/v1/learning/flashcards/" + retry.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token,
        HttpStatus.OK);
    JsonNode noDue = next(owner, "SPACED_REPETITION");
    assertThat(noDue.get("status").asText()).isEqualTo("NO_DUE");
    assertThat(noDue.get("nextReviewAt").isNull()).isFalse();
  }

  @Test
  void randomAssessmentCreatesSpacedProgressWithoutInventingHistoryOnUpgrade() throws Exception {
    Session owner = register();
    add(owner, "alpha");
    JsonNode card = next(owner, "RANDOM");
    http.post(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        Map.of("result", "REMEMBERED"),
        owner.token,
        HttpStatus.OK);
    Integer before =
        jdbc.queryForObject(
            "select recall_level from learning_progress where word_id = ?",
            Integer.class,
            UUID.fromString(card.get("wordId").asText()));
    assertThat(before).isEqualTo(1);
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    Integer after =
        jdbc.queryForObject(
            "select recall_level from learning_progress where word_id = ?",
            Integer.class,
            UUID.fromString(card.get("wordId").asText()));
    assertThat(after).isEqualTo(1);
    JsonNode noDue = next(owner, "SPACED_REPETITION");
    assertThat(noDue.get("status").asText()).isEqualTo("NO_DUE");
  }

  @Test
  void learnedStateSurvivesRecycleAndRestoreWithoutConsumingQuota() throws Exception {
    Session owner = register();
    add(owner, "alpha");
    UUID wordId = wordId(owner, "alpha");
    JsonNode before = http.get("/v1/me", owner.token, HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token, HttpStatus.OK);
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token, HttpStatus.OK);
    http.exchange(
        "/v1/words/" + wordId, HttpMethod.DELETE, null, owner.token, HttpStatus.NO_CONTENT);
    JsonNode restored =
        http.post("/v1/words/" + wordId + "/restore", Map.of(), owner.token, HttpStatus.OK);
    assertThat(restored.get("learned").asBoolean()).isTrue();
    JsonNode after = http.get("/v1/me", owner.token, HttpStatus.OK);
    assertThat(after.get("used")).isEqualTo(before.get("used"));
  }

  @Test
  void objectiveSuggestionUsesDistinctLocalDaysAndIgnoresDuplicates() throws Exception {
    Session owner = register("Europe/Istanbul");
    add(owner, "alpha");
    UUID wordId = wordId(owner, "alpha");
    UUID source = UUID.randomUUID();
    assertThat(outcomes.recordCorrect(owner.id, wordId, "TEST", source)).isTrue();
    assertThat(outcomes.recordCorrect(owner.id, wordId, "TEST", source)).isFalse();
    JsonNode one = http.get("/v1/learning/progress/" + wordId, owner.token, HttpStatus.OK);
    assertThat(one.get("learnedSuggested").asBoolean()).isFalse();
    LocalDate today = LocalDate.now(java.time.ZoneId.of("Europe/Istanbul"));
    for (int day = 1; day < 4; day++) {
      jdbc.update(
          """
          insert into learning_objective_days(owner_id, word_id, local_date, recorded_at)
          values (?, ?, ?, now())
          """,
          owner.id,
          wordId,
          today.minusDays(day));
    }
    JsonNode four = http.get("/v1/learning/progress/" + wordId, owner.token, HttpStatus.OK);
    assertThat(four.get("learnedSuggested").asBoolean()).isFalse();
    jdbc.update(
        """
        insert into learning_objective_days(owner_id, word_id, local_date, recorded_at)
        values (?, ?, ?, now())
        """,
        owner.id,
        wordId,
        today.minusDays(4));
    JsonNode five = http.get("/v1/learning/progress/" + wordId, owner.token, HttpStatus.OK);
    assertThat(five.get("learnedSuggested").asBoolean()).isTrue();
    assertThat(five.get("learned").asBoolean()).isFalse();
    http.put(
        "/v1/words/" + wordId + "/learned", Map.of("learned", true), owner.token, HttpStatus.OK);
    JsonNode learned = http.get("/v1/learning/progress/" + wordId, owner.token, HttpStatus.OK);
    assertThat(learned.get("learnedSuggested").asBoolean()).isFalse();
  }

  @Test
  void expiredSessionAndRevokedDeviceCannotPractice() throws Exception {
    Session owner = register();
    add(owner, "alpha");
    jdbc.update(
        "update sessions set expires_at = now() - interval '1 hour' where owner_id = ?", owner.id);
    http.exchange(
        "/v1/learning/flashcards/next",
        HttpMethod.POST,
        Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
        owner.token,
        HttpStatus.UNAUTHORIZED);
    Session other = register();
    add(other, "beta");
    jdbc.update("delete from sessions where owner_id = ?", other.id);
    jdbc.update("update devices set revoked_at = registered_at where owner_id = ?", other.id);
    http.exchange(
        "/v1/learning/flashcards/next",
        HttpMethod.POST,
        Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
        other.token,
        HttpStatus.UNAUTHORIZED);
  }

  @Test
  void premiumReplayAfterDowngradeHonorsCurrentAccess() throws Exception {
    Session owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    addPair(owner, "abandon", "en", "tr");
    addPair(owner, "Haus", "de", "fr");
    JsonNode card = next(owner, "SPACED_REPETITION");
    expirePremium(owner.id);
    http.post(
        "/v1/me/language-pair",
        Map.of("sourceLanguage", "en", "targetLanguage", "tr"),
        owner.token,
        HttpStatus.NO_CONTENT);
    if ("Haus".equals(card.get("word").asText())) {
      http.exchange(
          "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
          HttpMethod.POST,
          Map.of("result", "REMEMBERED"),
          owner.token,
          HttpStatus.NOT_FOUND);
    } else {
      http.post(
          "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
          Map.of("result", "REMEMBERED"),
          owner.token,
          HttpStatus.OK);
    }
    http.exchange(
        "/v1/learning/flashcards/next",
        HttpMethod.POST,
        Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
        owner.token,
        HttpStatus.FORBIDDEN);
  }

  @Test
  void twoDevicesShareTheSameAccountCycle() throws Exception {
    Session owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    add(owner, "alpha");
    add(owner, "beta");
    JsonNode secondLogin =
        http.post(
            "/v1/login",
            DeviceAuthFixtures.login(
                owner.email, owner.password, UUID.randomUUID().toString(), null),
            null,
            HttpStatus.OK);
    JsonNode first = next(owner, "RANDOM");
    JsonNode second =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            secondLogin.get("token").asText(),
            HttpStatus.OK);
    assertThat(second.get("wordId").asText()).isNotEqualTo(first.get("wordId").asText());
    Integer interactions =
        jdbc.queryForObject(
            "select count(*) from learning_interactions where owner_id = ?",
            Integer.class,
            owner.id);
    assertThat(interactions).isEqualTo(2);
  }

  @Test
  void threePremiumDevicesShareOneDurableRound() throws Exception {
    Session owner = register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id);
    add(owner, "alpha");
    add(owner, "beta");
    add(owner, "gamma");
    JsonNode secondLogin =
        http.post(
            "/v1/login",
            DeviceAuthFixtures.login(
                owner.email, owner.password, UUID.randomUUID().toString(), null),
            null,
            HttpStatus.OK);
    JsonNode thirdLogin =
        http.post(
            "/v1/login",
            DeviceAuthFixtures.login(
                owner.email, owner.password, UUID.randomUUID().toString(), null),
            null,
            HttpStatus.OK);
    JsonNode first = next(owner, "SPACED_REPETITION");
    JsonNode second =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            secondLogin.get("token").asText(),
            HttpStatus.OK);
    JsonNode third =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            thirdLogin.get("token").asText(),
            HttpStatus.OK);
    Set<String> words = new HashSet<>();
    words.add(first.get("wordId").asText());
    words.add(second.get("wordId").asText());
    words.add(third.get("wordId").asText());
    assertThat(words).hasSize(3);
  }

  private Session register() throws Exception {
    return register("UTC");
  }

  private Session register(String zone) throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    String installationId = UUID.randomUUID().toString();
    JsonNode body =
        http.post(
            "/v1/register",
            DeviceAuthFixtures.register(email, password, zone, installationId),
            null,
            HttpStatus.CREATED);
    UUID id = jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    return new Session(
        id,
        body.get("token").asText(),
        email,
        password,
        installationId,
        body.get("deviceCredential").asText());
  }

  private JsonNode next(Session owner, String mode) throws Exception {
    return http.post(
        "/v1/learning/flashcards/next",
        Map.of("requestId", UUID.randomUUID(), "mode", mode),
        owner.token,
        HttpStatus.OK);
  }

  private void add(Session owner, String word) throws Exception {
    http.post(
        "/v1/words", VocabularyFixtures.payload(word, "anlam"), owner.token, HttpStatus.CREATED);
  }

  private void addTyped(Session owner, String word, String entryType) throws Exception {
    http.post(
        "/v1/words",
        Map.of(
            "word",
            word,
            "sourceLanguage",
            "en",
            "targetLanguage",
            "tr",
            "entryType",
            entryType,
            "meanings",
            List.of(Map.of("meaning", "anlam"))),
        owner.token,
        HttpStatus.CREATED);
  }

  private void addPair(Session owner, String word, String source, String target) throws Exception {
    http.post(
        "/v1/words",
        Map.of(
            "word",
            word,
            "sourceLanguage",
            source,
            "targetLanguage",
            target,
            "meanings",
            List.of(Map.of("meaning", "anlam"))),
        owner.token,
        HttpStatus.CREATED);
  }

  private UUID wordId(Session owner, String word) throws Exception {
    JsonNode listed = http.get("/v1/words", owner.token, HttpStatus.OK);
    for (JsonNode item : listed.get("items")) {
      if (word.equals(item.get("word").asText())) {
        return UUID.fromString(item.get("id").asText());
      }
    }
    throw new AssertionError(word);
  }

  private void expirePremium(UUID ownerId) {
    jdbc.update(
        """
        update subscriptions
        set status = 'EXPIRED', auto_renew_enabled = false, expires_at = now() - interval '1 day'
        where owner_id = ?
        """,
        ownerId);
    jdbc.update(
        """
        update subscription_transactions
        set coverage_end_at = now() - interval '1 day'
        where owner_id = ?
        """,
        ownerId);
  }

  private record Session(
      UUID id,
      String token,
      String email,
      String password,
      String installationId,
      String credential) {
    Session withToken(String nextToken) {
      return new Session(id, nextToken, email, password, installationId, credential);
    }
  }
}
