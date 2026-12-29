package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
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

  private static final String PASSWORD = "privacy-password-MARKER";
  private static final String EMAIL_MARKER = "privacy-email-marker@example.org";
  private static final String WORD_MARKER = "privacy-word-MARKER";
  private static final String MEANING_MARKER = "privacy-meaning-MARKER";
  private static final String SYNONYM_MARKER = "privacy-synonym-MARKER";
  private static final String QUERY_MARKER = "privacy-query-MARKER";

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;

  private ListAppender<ILoggingEvent> appender;
  private Logger root;

  @BeforeEach
  void attachLogs() {
    root = (Logger) LoggerFactory.getLogger("life.awordlater");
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
                post("/v1/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            Map.of("email", EMAIL_MARKER, "password", PASSWORD, "zone", "UTC"))))
            .andExpect(status().isCreated())
            .andReturn();
    String token =
        mapper.readTree(registered.getResponse().getContentAsString()).get("token").asText();
    String passwordHash =
        jdbc.queryForObject(
            "select password_hash from accounts where email = ?", String.class, EMAIL_MARKER);
    String digest = jdbc.queryForObject("select token_digest from sessions", String.class);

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
                post("/v1/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            Map.of("email", EMAIL_MARKER, "password", PASSWORD, "zone", "UTC"))))
            .andExpect(status().isConflict())
            .andReturn();
    MvcResult unexpected =
        mvc.perform(
                get("/v1/probe/privacy?secret=" + QUERY_MARKER)
                    .header("Authorization", "Bearer " + token)
                    .header("X-Trace-Id", "trace-privacy-01"))
            .andReturn();

    String logs = joinedLogs();
    String bodies =
        registered.getResponse().getContentAsString()
            + duplicate.getResponse().getContentAsString()
            + unexpected.getResponse().getContentAsString();

    assertThat(unexpected.getResponse().getStatus()).isEqualTo(500);
    assertThat(unexpected.getResponse().getHeader("X-Trace-Id")).isEqualTo("trace-privacy-01");
    assertThat(duplicate.getResponse().getContentAsString()).isNullOrEmpty();
    assertThat(logs)
        .contains("trace-privacy-01")
        .contains("INTERNAL_SERVER_ERROR")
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
        .doesNotContain("privacy-probe-secret");
    assertThat(bodies)
        .doesNotContain(PASSWORD)
        .doesNotContain(passwordHash)
        .doesNotContain(digest)
        .doesNotContain("privacy-probe-secret");
    assertThat(errorEvents()).isEqualTo(1);
    assertThat(logs).contains("unexpected_failure");
  }

  @Test
  void expectedBusinessErrorsDoNotCreateErrorStackTraces() throws Exception {
    mvc.perform(get("/v1/words")).andExpect(status().isUnauthorized());
    assertThat(errorEvents()).isZero();
    assertThat(joinedLogs()).doesNotContain("Unauthorized");
  }

  private long errorEvents() {
    return appender.list.stream()
        .filter(event -> event.getLevel().toString().equals("ERROR"))
        .count();
  }

  private String joinedLogs() {
    StringBuilder logs = new StringBuilder();
    for (ILoggingEvent event : appender.list) {
      logs.append(event.getFormattedMessage()).append('\n');
      if (event.getThrowableProxy() != null) {
        logs.append(event.getThrowableProxy().getMessage()).append('\n');
      }
    }
    return logs.toString();
  }

  @TestConfiguration
  static class ProbeConfiguration {
    @Bean
    PrivacyProbeController privacyProbeController() {
      return new PrivacyProbeController();
    }
  }

  @RestController
  static class PrivacyProbeController {
    @GetMapping("/v1/probe/privacy")
    void unexpected() {
      throw new IllegalStateException("privacy-probe-secret");
    }
  }
}
