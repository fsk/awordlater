package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.ai.provider.MockAiControl;
import life.awordlater.usage.MembershipFixtures;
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
class AiAcceptanceIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired MockAiControl mockAi;
  @Autowired MutableClockConfiguration.MutableClock clock;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    mockAi.reset();
    http = new AiHttpSupport(rest, mapper, jdbc, port);
    jdbc.update("delete from shared_dictionary_reports");
    jdbc.update("update shared_dictionary_entries set current_version_id = null");
    jdbc.update("delete from shared_dictionary_examples");
    jdbc.update("delete from shared_dictionary_relations");
    jdbc.update("delete from shared_dictionary_meanings");
    jdbc.update("delete from shared_dictionary_versions");
    jdbc.update("delete from shared_dictionary_generations");
    jdbc.update("delete from shared_dictionary_entries");
    jdbc.update("delete from ai_quota_reservations");
    jdbc.update("delete from ai_usage_daily");
  }

  @Test
  void generationAroundLocalMidnightUsesTheAccountLocalDate() throws Exception {
    clock.setInstant(Instant.parse("2026-03-08T04:30:00Z"));
    AiHttpSupport.Account owner = http.register("America/New_York");
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    JsonNode before =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("abandon"),
            owner.token(),
            HttpStatus.OK);
    assertThat(before.get("quota").get("used").asInt()).isEqualTo(1);
    JsonNode usageBefore = http.get("/v1/me/ai-usage", owner.token(), HttpStatus.OK);
    assertThat(usageBefore.get("date").asText()).isEqualTo("2026-03-07");

    clock.setInstant(Instant.parse("2026-03-08T05:30:00Z"));
    JsonNode usageAfter = http.get("/v1/me/ai-usage", owner.token(), HttpStatus.OK);
    assertThat(usageAfter.get("date").asText()).isEqualTo("2026-03-08");
    assertThat(usageAfter.get("used").asInt()).isZero();
    JsonNode after =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("give up"),
            owner.token(),
            HttpStatus.OK);
    assertThat(after.get("quota").get("used").asInt()).isEqualTo(1);
  }

  @Test
  void dstForwardKeepsTheLocalUsageDate() throws Exception {
    clock.setInstant(Instant.parse("2026-03-08T06:30:00Z"));
    AiHttpSupport.Account owner = http.register("America/New_York");
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        owner.token(),
        HttpStatus.OK);
    clock.setInstant(Instant.parse("2026-03-08T07:30:00Z"));
    JsonNode usage = http.get("/v1/me/ai-usage", owner.token(), HttpStatus.OK);
    assertThat(usage.get("date").asText()).isEqualTo("2026-03-08");
    assertThat(usage.get("used").asInt()).isEqualTo(1);
  }

  @Test
  void dstBackwardKeepsTheLocalUsageDate() throws Exception {
    clock.setInstant(Instant.parse("2026-11-01T05:30:00Z"));
    AiHttpSupport.Account owner = http.register("America/New_York");
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        owner.token(),
        HttpStatus.OK);
    clock.setInstant(Instant.parse("2026-11-01T06:30:00Z"));
    JsonNode usage = http.get("/v1/me/ai-usage", owner.token(), HttpStatus.OK);
    assertThat(usage.get("date").asText()).isEqualTo("2026-11-01");
    assertThat(usage.get("used").asInt()).isEqualTo(1);
  }

  @Test
  void outstandingReservationSurvivesASecondLookupWithoutDoubleConsume() throws Exception {
    clock.setInstant(Instant.parse("2026-06-01T12:00:00Z"));
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    UUID attempt = UUID.randomUUID();
    jdbc.update(
        """
        insert into ai_usage_daily(owner_id, usage_date, successful_count, created_at, updated_at)
        values (?, date '2026-06-01', 0, now(), now())
        """,
        owner.id());
    jdbc.update(
        """
        insert into ai_quota_reservations(
            id, owner_id, usage_date, attempt_id, status, reserved_at, expires_at)
        values (?, ?, date '2026-06-01', ?, 'RESERVED', ?, ?)
        """,
        UUID.randomUUID(),
        owner.id(),
        attempt,
        java.sql.Timestamp.from(Instant.parse("2026-06-01T12:00:00Z")),
        java.sql.Timestamp.from(Instant.parse("2026-06-01T12:00:45Z")));
    JsonNode usage = http.get("/v1/me/ai-usage", owner.token(), HttpStatus.OK);
    assertThat(usage.get("reserved").asInt()).isEqualTo(1);
    clock.setInstant(Instant.parse("2026-06-01T12:00:45Z"));
    JsonNode expired = http.get("/v1/me/ai-usage", owner.token(), HttpStatus.OK);
    assertThat(expired.get("reserved").asInt()).isZero();
  }
}
