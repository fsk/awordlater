package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("prod")
class LoggingPrivacyProdIT {

  private static final String PASSWORD = "privacy-prod-password-MARKER";
  private static final String EMAIL = "privacy-prod-email-marker@example.org";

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
  void productionProfileHidesRejectedEmail() throws Exception {
    mvc.perform(
            post("/v1/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    mapper.writeValueAsString(
                        Map.of("email", EMAIL, "password", PASSWORD, "zone", "UTC"))))
        .andExpect(status().isCreated());
    mvc.perform(
            post("/v1/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    mapper.writeValueAsString(
                        Map.of("email", EMAIL, "password", PASSWORD, "zone", "UTC"))))
        .andExpect(status().isConflict());

    StringBuilder logs = new StringBuilder();
    for (ILoggingEvent event : appender.list) {
      logs.append(event.getFormattedMessage()).append('\n');
      IThrowableProxy throwable = event.getThrowableProxy();
      while (throwable != null) {
        logs.append(throwable.getMessage()).append('\n');
        throwable = throwable.getCause();
      }
    }
    assertThat(logs.toString()).doesNotContain(PASSWORD).doesNotContain(EMAIL);
  }
}
