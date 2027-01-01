package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
class LearningSecurityIT {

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
  void anonymousLearningRequestsAreRejected() throws Exception {
    http.exchange(
        "/v1/learning/flashcards/next",
        HttpMethod.POST,
        Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
        null,
        HttpStatus.UNAUTHORIZED);
    http.exchange("/v1/learning/progress", HttpMethod.GET, null, null, HttpStatus.UNAUTHORIZED);
  }

  @Test
  void foreignInteractionsAndWordsStayHidden() throws Exception {
    AiHttpSupport.Account owner = http.register();
    AiHttpSupport.Account other = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    JsonNode card =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    http.exchange(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        HttpMethod.POST,
        Map.of("result", "REMEMBERED"),
        other.token(),
        HttpStatus.NOT_FOUND);
    http.exchange(
        "/v1/learning/progress/" + card.get("wordId").asText(),
        HttpMethod.GET,
        null,
        other.token(),
        HttpStatus.NOT_FOUND);
    http.exchange(
        "/v1/words/" + card.get("wordId").asText() + "/learned",
        HttpMethod.PUT,
        Map.of("learned", true),
        other.token(),
        HttpStatus.NOT_FOUND);
  }

  @Test
  void clientsCannotSubmitObjectiveCorrectnessOrScheduling() throws Exception {
    AiHttpSupport.Account owner = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    JsonNode card =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    http.exchange(
        "/v1/learning/flashcards/" + card.get("interactionId").asText() + "/assessment",
        HttpMethod.POST,
        Map.of("result", "REMEMBERED", "correct", true, "recallLevel", 7),
        owner.token(),
        HttpStatus.OK);
    Integer days =
        jdbc.queryForObject(
            "select count(*) from learning_objective_days where owner_id = ?",
            Integer.class,
            owner.id());
    assertThat(days).isZero();
    Integer level =
        jdbc.queryForObject(
            "select recall_level from learning_progress where owner_id = ?",
            Integer.class,
            owner.id());
    assertThat(level).isEqualTo(1);
  }

  @Test
  void foreignHistoryDoesNotLeakAnotherAccountsAssessments() throws Exception {
    AiHttpSupport.Account owner = http.register();
    AiHttpSupport.Account other = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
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
    JsonNode foreign = http.get("/v1/learning/history", other.token(), HttpStatus.OK);
    assertThat(foreign.get("items")).isEmpty();
  }

  @Test
  void pendingDeviceSelectionBlocksLearning() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    JsonNode registered =
        http.post(
            "/v1/register",
            life.awordlater.device.DeviceAuthFixtures.register(
                email, password, "UTC", UUID.randomUUID().toString()),
            null,
            HttpStatus.CREATED);
    String token = registered.get("token").asText();
    http.post("/v1/words", VocabularyFixtures.payload("alpha", "a"), token, HttpStatus.CREATED);
    UUID ownerId =
        jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    MembershipFixtures.grantMonthlyPremium(jdbc, ownerId);
    http.post(
        "/v1/login",
        life.awordlater.device.DeviceAuthFixtures.login(
            email, password, UUID.randomUUID().toString(), null),
        null,
        HttpStatus.OK);
    http.post(
        "/v1/login",
        life.awordlater.device.DeviceAuthFixtures.login(
            email, password, UUID.randomUUID().toString(), null),
        null,
        HttpStatus.OK);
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
    http.exchange(
        "/v1/learning/flashcards/next",
        HttpMethod.POST,
        Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
        token,
        HttpStatus.CONFLICT);
  }
}
