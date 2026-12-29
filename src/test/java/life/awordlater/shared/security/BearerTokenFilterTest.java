package life.awordlater.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.FilterChain;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import life.awordlater.shared.exception.PersistenceErrorTranslator;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.CannotCreateTransactionException;

class BearerTokenFilterTest {

  private static final String TOKEN = "a".repeat(64);

  private AuthenticatedAccountLookup accounts;
  private BearerTokenFilter filter;
  private ListAppender<ILoggingEvent> appender;
  private Logger logger;

  @BeforeEach
  void setUp() {
    accounts = mock(AuthenticatedAccountLookup.class);
    TokenService tokens = mock(TokenService.class);
    when(tokens.isWellFormed(TOKEN)).thenReturn(true);
    when(tokens.digest(TOKEN)).thenReturn("digest-value");
    filter =
        new BearerTokenFilter(
            tokens,
            accounts,
            Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC),
            new PersistenceExceptionClassifier(),
            new PersistenceErrorTranslator());
    logger = (Logger) LoggerFactory.getLogger(BearerTokenFilter.class);
    appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
  }

  @AfterEach
  void tearDown() {
    logger.detachAppender(appender);
  }

  @Test
  void connectionFailureReturns500AndLogsDatabaseUnavailable() throws Exception {
    when(accounts.findActiveByTokenDigest(any(), any()))
        .thenThrow(new CannotGetJdbcConnectionException("down"));

    MockHttpServletResponse response = invoke();

    assertThat(response.getStatus()).isEqualTo(500);
    assertThat(joinedLogs())
        .contains("DATABASE_UNAVAILABLE")
        .contains("UNRESOLVED_ROUTE")
        .doesNotContain(TOKEN)
        .doesNotContain("Authorization")
        .doesNotContain("digest-value")
        .doesNotContain("privacy-path-MARKER")
        .doesNotContain("privacy-query-MARKER");
  }

  @Test
  void transactionCreationFailureIsNotMappedToUnauthorized() throws Exception {
    when(accounts.findActiveByTokenDigest(any(), any()))
        .thenThrow(new CannotCreateTransactionException("tx"));

    MockHttpServletResponse response = invoke();

    assertThat(response.getStatus()).isEqualTo(500);
    assertThat(joinedLogs()).contains("DATABASE_UNAVAILABLE");
  }

  @Test
  void integrityFailureIsNotClassifiedAsDatabaseUnavailable() throws Exception {
    when(accounts.findActiveByTokenDigest(any(), any()))
        .thenThrow(
            new DataIntegrityViolationException(
                "constraint", new SQLException("duplicate", "23505")));

    MockHttpServletResponse response = invoke();

    assertThat(response.getStatus()).isEqualTo(500);
    assertThat(joinedLogs())
        .contains("INTERNAL_SERVER_ERROR")
        .doesNotContain("DATABASE_UNAVAILABLE")
        .doesNotContain("duplicate");
  }

  @Test
  void missingTokenDoesNotQueryTheStore() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/words");
    MockHttpServletResponse response = new MockHttpServletResponse();
    FilterChain chain = mock(FilterChain.class);

    filter.doFilter(request, response, chain);

    verify(accounts, never()).findActiveByTokenDigest(any(), any());
    verify(chain).doFilter(request, response);
  }

  private MockHttpServletResponse invoke() throws Exception {
    MockHttpServletRequest request =
        new MockHttpServletRequest("GET", "/v1/words/privacy-path-MARKER");
    request.addHeader("Authorization", "Bearer " + TOKEN);
    request.setQueryString("secret=privacy-query-MARKER");
    MockHttpServletResponse response = new MockHttpServletResponse();
    FilterChain chain = mock(FilterChain.class);
    filter.doFilter(request, response, chain);
    verify(chain, never()).doFilter(any(), any());
    return response;
  }

  private String joinedLogs() {
    StringBuilder logs = new StringBuilder();
    for (ILoggingEvent event : appender.list) {
      logs.append(event.getFormattedMessage()).append('\n');
    }
    return logs.toString();
  }
}
