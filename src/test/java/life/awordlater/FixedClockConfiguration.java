package life.awordlater;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration
public class FixedClockConfiguration {

  public static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");
  public static final Instant PLAN_START = Instant.parse("2026-12-27T12:02:00Z");
  public static final Instant MULTI_DAY_PLAN_START = Instant.parse("2026-12-27T23:55:00Z");

  @Bean
  @Primary
  Clock fixedClock() {
    return Clock.fixed(NOW, ZoneOffset.UTC);
  }
}
