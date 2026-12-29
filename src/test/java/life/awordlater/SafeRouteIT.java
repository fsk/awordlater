package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerMapping;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@Import(SafeRouteIT.ProbeConfiguration.class)
class SafeRouteIT {

  private static final String PATH_MARKER = "privacy-route-MARKER";
  private static final String QUERY_MARKER = "privacy-route-query-MARKER";

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper mapper;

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
  void unresolvedAndSensitivePathsStayOutOfDiagnostics() throws Exception {
    String token = register();

    mvc.perform(get("/v1/words")).andExpect(status().isUnauthorized());
    mvc.perform(get("/v1/" + PATH_MARKER).header("Authorization", "Bearer " + token));
    mvc.perform(
        get("/v1/words/%70" + PATH_MARKER)
            .header("Authorization", "Bearer " + token)
            .queryParam("secret", QUERY_MARKER));
    mvc.perform(
        get("/v1/" + "x".repeat(180) + PATH_MARKER).header("Authorization", "Bearer " + token));
    MvcResult unexpected =
        mvc.perform(
                get("/v1/probe/route")
                    .header("Authorization", "Bearer " + token)
                    .header("X-Trace-Id", "trace-route-01"))
            .andReturn();

    String logs = joinedLogs();
    assertThat(unexpected.getResponse().getStatus()).isEqualTo(500);
    assertThat(logs)
        .contains("/v1/probe/route")
        .contains("trace-route-01")
        .doesNotContain(PATH_MARKER)
        .doesNotContain(QUERY_MARKER)
        .doesNotContain("%70" + PATH_MARKER);
  }

  private String register() throws Exception {
    MvcResult registered =
        mvc.perform(
                postJson(
                    Map.of(
                        "email",
                        UUID.randomUUID() + "@example.org",
                        "password",
                        "route-password-1",
                        "zone",
                        "UTC")))
            .andExpect(status().isCreated())
            .andReturn();
    return mapper.readTree(registered.getResponse().getContentAsString()).get("token").asText();
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder postJson(
      Map<String, String> body) throws Exception {
    return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/v1/register")
        .contentType(MediaType.APPLICATION_JSON)
        .content(mapper.writeValueAsString(body));
  }

  private String joinedLogs() {
    StringBuilder logs = new StringBuilder();
    for (ILoggingEvent event : appender.list) {
      logs.append(event.getFormattedMessage()).append('\n');
    }
    return logs.toString();
  }

  @TestConfiguration
  static class ProbeConfiguration {
    @Bean
    RouteProbeController routeProbeController() {
      return new RouteProbeController();
    }
  }

  @RestController
  static class RouteProbeController {
    @GetMapping("/v1/probe/route")
    void unexpected(jakarta.servlet.http.HttpServletRequest request) {
      if (request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) == null) {
        throw new IllegalStateException("missing-route-template");
      }
      throw new IllegalStateException("route-probe");
    }
  }
}
