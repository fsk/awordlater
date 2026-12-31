package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@Import(LoggingPrivacyIT.ProbeConfiguration.class)
class LoggingPrivacyIT {

  static final String PASSWORD = "privacy-password-MARKER";
  static final String EMAIL_MARKER = "privacy-email-marker@example.org";
  static final String WORD_MARKER = "privacy-word-MARKER";
  static final String MEANING_MARKER = "privacy-meaning-MARKER";
  static final String SYNONYM_MARKER = "privacy-synonym-MARKER";
  static final String QUERY_MARKER = "privacy-query-MARKER";
  static final String PATH_MARKER = "privacy-path-MARKER";
  static final String REJECTED_MARKER = "privacy-rejected-MARKER";

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;

  private ListAppender<ILoggingEvent> appender;
  private Logger root;

  @BeforeEach
  void attachLogs() {
    root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    appender = new ListAppender<>();
    appender.start();
    root.addAppender(appender);
  }

  @AfterEach
  void detachLogs() {
    root.detachAppender(appender);
  }

  @Test
  void unexpectedAndPersistenceFailuresDoNotLeakSensitiveMarkers() throws Exception {
    MvcResult registered =
        mvc.perform(
                post("/v2/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            life.awordlater.device.DeviceAuthFixtures.register(
                                EMAIL_MARKER, PASSWORD))))
            .andExpect(status().isCreated())
            .andReturn();
    String token =
        mapper.readTree(registered.getResponse().getContentAsString()).get("token").asText();
    String passwordHash =
        jdbc.queryForObject(
            "select password_hash from accounts where email = ?", String.class, EMAIL_MARKER);
    String digest =
        jdbc.queryForObject(
            """
            select sessions.token_digest
            from sessions
            join accounts on accounts.id = sessions.owner_id
            where accounts.email = ?
            """,
            String.class,
            EMAIL_MARKER);

    mvc.perform(
            post("/v1/words")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .content(
                    mapper.writeValueAsString(
                        Map.of(
                            "word",
                            WORD_MARKER,
                            "meanings",
                            List.of(MEANING_MARKER),
                            "synonyms",
                            List.of(SYNONYM_MARKER)))))
        .andExpect(status().isCreated());

    MvcResult duplicate =
        mvc.perform(
                post("/v2/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            life.awordlater.device.DeviceAuthFixtures.register(
                                EMAIL_MARKER, PASSWORD))))
            .andExpect(status().isConflict())
            .andReturn();
    MvcResult unique =
        mvc.perform(
                get("/v1/probe/unique?secret=" + QUERY_MARKER)
                    .header("Authorization", "Bearer " + token))
            .andReturn();
    MvcResult check =
        mvc.perform(
                get("/v1/probe/check")
                    .header("Authorization", "Bearer " + token)
                    .queryParam("secret", QUERY_MARKER))
            .andReturn();
    MvcResult failedTx =
        mvc.perform(get("/v1/probe/tx").header("Authorization", "Bearer " + token)).andReturn();
    MvcResult validation =
        mvc.perform(
                post("/v2/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            Map.of(
                                "email",
                                EMAIL_MARKER + " not-an-email",
                                "password",
                                PASSWORD,
                                "zone",
                                "UTC"))))
            .andExpect(status().isBadRequest())
            .andReturn();
    MvcResult unexpected =
        mvc.perform(
                get("/v1/probe/privacy?secret=" + QUERY_MARKER)
                    .header("Authorization", "Bearer " + token)
                    .header("X-Trace-Id", "trace-privacy-01"))
            .andReturn();
    MvcResult unresolved =
        mvc.perform(
                get("/v1/" + PATH_MARKER + "?secret=" + QUERY_MARKER)
                    .header("Authorization", "Bearer " + token))
            .andReturn();

    String logs = joinedLogs();
    String bodies =
        registered.getResponse().getContentAsString()
            + duplicate.getResponse().getContentAsString()
            + unique.getResponse().getContentAsString()
            + check.getResponse().getContentAsString()
            + failedTx.getResponse().getContentAsString()
            + validation.getResponse().getContentAsString()
            + unexpected.getResponse().getContentAsString()
            + unresolved.getResponse().getContentAsString();
    String headers =
        unexpected.getResponse().getHeaderNames().stream()
            .map(name -> name + "=" + unexpected.getResponse().getHeader(name))
            .reduce("", (left, right) -> left + right + "\n");

    assertThat(unexpected.getResponse().getStatus()).isEqualTo(500);
    assertThat(unexpected.getResponse().getHeader("X-Trace-Id")).isEqualTo("trace-privacy-01");
    assertThat(duplicate.getResponse().getContentAsString()).isNullOrEmpty();
    assertThat(unique.getResponse().getStatus()).isEqualTo(500);
    assertThat(check.getResponse().getStatus()).isEqualTo(500);
    assertThat(failedTx.getResponse().getStatus()).isEqualTo(500);
    assertThat(logs)
        .contains("trace-privacy-01")
        .contains("INTERNAL_SERVER_ERROR")
        .contains("unexpected_failure")
        .doesNotContain(PASSWORD)
        .doesNotContain(passwordHash)
        .doesNotContain(EMAIL_MARKER)
        .doesNotContain(token)
        .doesNotContain("Bearer " + token)
        .doesNotContain(digest)
        .doesNotContain(WORD_MARKER)
        .doesNotContain(MEANING_MARKER)
        .doesNotContain(SYNONYM_MARKER)
        .doesNotContain(QUERY_MARKER)
        .doesNotContain(PATH_MARKER)
        .doesNotContain(REJECTED_MARKER)
        .doesNotContain("privacy-probe-secret");
    assertThat(bodies)
        .doesNotContain(PASSWORD)
        .doesNotContain(passwordHash)
        .doesNotContain(digest)
        .doesNotContain("privacy-probe-secret")
        .doesNotContain(REJECTED_MARKER);
    assertThat(headers)
        .doesNotContain(PASSWORD)
        .doesNotContain(token)
        .doesNotContain(EMAIL_MARKER)
        .doesNotContain(QUERY_MARKER);
    assertThat(applicationErrorCount("unexpected_failure")).isEqualTo(2);
    assertThat(applicationErrorCount("path=/v1/probe/privacy")).isEqualTo(1);
    assertThat(applicationErrorCount("path=/v1/probe/tx")).isEqualTo(1);
    assertThat(logs).contains("uq_sessions_token_digest").contains("23505");
  }

  @Test
  @DirtiesContext
  void authenticationPersistenceFailureDoesNotLeakTokenOrDigest() throws Exception {
    String email = "privacy-auth-" + UUID.randomUUID() + "@example.org";
    MvcResult registered =
        mvc.perform(
                post("/v2/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            life.awordlater.device.DeviceAuthFixtures.register(email, PASSWORD))))
            .andExpect(status().isCreated())
            .andReturn();
    String token =
        mapper.readTree(registered.getResponse().getContentAsString()).get("token").asText();
    String digest =
        jdbc.queryForObject(
            """
            select sessions.token_digest
            from sessions
            join accounts on accounts.id = sessions.owner_id
            where accounts.email = ?
            """,
            String.class,
            email);
    dataSource.unwrap(HikariDataSource.class).close();

    MvcResult failed =
        mvc.perform(
                get("/v1/words/" + PATH_MARKER)
                    .header("Authorization", "Bearer " + token)
                    .queryParam("secret", QUERY_MARKER))
            .andReturn();

    String logs = joinedLogs();
    assertThat(failed.getResponse().getStatus()).isEqualTo(500);
    assertThat(failed.getResponse().getContentAsString()).isNullOrEmpty();
    assertThat(logs)
        .contains("authentication_persistence_failure")
        .contains("UNRESOLVED_ROUTE")
        .doesNotContain(token)
        .doesNotContain(digest)
        .doesNotContain(PASSWORD)
        .doesNotContain(PATH_MARKER)
        .doesNotContain(QUERY_MARKER);
  }

  @Test
  void expectedBusinessErrorsDoNotCreateErrorStackTraces() throws Exception {
    mvc.perform(get("/v1/words")).andExpect(status().isUnauthorized());
    assertThat(applicationErrorCount("unexpected_failure")).isZero();
    assertThat(joinedLogs()).doesNotContain("Unauthorized");
  }

  private long applicationErrorCount(String event) {
    return appender.list.stream()
        .filter(item -> item.getLevel().toString().equals("ERROR"))
        .filter(item -> item.getFormattedMessage().contains(event))
        .count();
  }

  private String joinedLogs() {
    StringBuilder logs = new StringBuilder();
    for (ILoggingEvent event : appender.list) {
      logs.append(event.getLoggerName())
          .append(' ')
          .append(event.getFormattedMessage())
          .append('\n');
      if (event.getMDCPropertyMap() != null) {
        logs.append(event.getMDCPropertyMap()).append('\n');
      }
      IThrowableProxy throwable = event.getThrowableProxy();
      while (throwable != null) {
        logs.append(throwable.getClassName())
            .append(' ')
            .append(throwable.getMessage())
            .append('\n');
        logs.append(ThrowableProxyUtil.asString(throwable)).append('\n');
        throwable = throwable.getCause();
      }
    }
    return logs.toString();
  }

  @TestConfiguration
  static class ProbeConfiguration {
    @Bean
    PrivacyProbeController privacyProbeController(JdbcTemplate jdbc) {
      return new PrivacyProbeController(jdbc);
    }
  }

  @RestController
  static class PrivacyProbeController {
    private final JdbcTemplate jdbc;

    PrivacyProbeController(JdbcTemplate jdbc) {
      this.jdbc = jdbc;
    }

    @GetMapping("/v1/probe/privacy")
    void unexpected() {
      throw new IllegalStateException("privacy-probe-secret");
    }

    @GetMapping("/v1/probe/unique")
    void uniqueViolation() {
      String digest =
          jdbc.queryForObject("select token_digest from sessions limit 1", String.class);
      UUID ownerId = jdbc.queryForObject("select owner_id from sessions limit 1", UUID.class);
      jdbc.update(
          """
          insert into sessions(id, token_digest, owner_id, expires_at, created_at, updated_at)
          values (?, ?, ?, now() + interval '1 day', now(), now())
          """,
          UUID.randomUUID(),
          digest,
          ownerId);
    }

    @GetMapping("/v1/probe/check")
    void checkViolation() {
      UUID ownerId = jdbc.queryForObject("select owner_id from words limit 1", UUID.class);
      jdbc.update(
          """
          insert into words(
              id, owner_id, word, language, synonyms_specified, created_at, updated_at, version)
          values (?, ?, '   ', ?, false, now(), now(), 0)
          """,
          UUID.randomUUID(),
          ownerId,
          REJECTED_MARKER);
    }

    @GetMapping("/v1/probe/tx")
    @Transactional
    void failedTransaction() {
      jdbc.update(
          """
          insert into accounts(
              id, email, password_hash, time_zone, created_at, updated_at, version)
          values (?, ?, 'hash', 'UTC', now(), now(), 0)
          """,
          UUID.randomUUID(),
          "tx-" + EMAIL_MARKER);
      throw new IllegalStateException("privacy-probe-secret");
    }
  }
}
