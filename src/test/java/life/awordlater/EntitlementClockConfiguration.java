package life.awordlater;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration
public class EntitlementClockConfiguration {

  public static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");

  @Bean
  @Primary
  Clock entitlementClock() {
    return Clock.fixed(NOW, ZoneOffset.UTC);
  }
}
