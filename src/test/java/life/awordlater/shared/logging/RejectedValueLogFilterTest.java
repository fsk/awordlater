package life.awordlater.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.core.spi.FilterReply;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class RejectedValueLogFilterTest {

  private final RejectedValueLogFilter filter = new RejectedValueLogFilter();
  private final Logger logger =
      (Logger) LoggerFactory.getLogger("org.hibernate.engine.jdbc.spi.SqlExceptionHelper");

  @Test
  void deniesPostgresRejectedValueDetails() {
    assertThat(
            filter.decide(
                null,
                logger,
                Level.WARN,
                "Detail: Key (email)=(privacy-email-marker@example.org) already exists.",
                null,
                null))
        .isEqualTo(FilterReply.DENY);
    assertThat(
            filter.decide(
                null,
                logger,
                Level.WARN,
                "ERROR: duplicate key",
                null,
                new IllegalStateException("Failing row contains (privacy-meaning-MARKER)")))
        .isEqualTo(FilterReply.DENY);
  }

  @Test
  void keepsSafeConstraintDiagnostics() {
    assertThat(
            filter.decide(
                null,
                logger,
                Level.WARN,
                "SQLState: 23505 constraint=uq_accounts_email",
                null,
                null))
        .isEqualTo(FilterReply.NEUTRAL);
  }
}
