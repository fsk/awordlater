package life.awordlater.usage.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class UsageDateTest {

  @Test
  void istanbulLocalDateFollowsUserMidnight() {
    Clock clock = Clock.fixed(Instant.parse("2026-12-27T21:30:00Z"), ZoneId.of("UTC"));
    LocalDate istanbul = LocalDate.now(clock.withZone(ZoneId.of("Europe/Istanbul")));
    LocalDate utc = LocalDate.now(clock.withZone(ZoneId.of("UTC")));
    assertThat(istanbul).isEqualTo(LocalDate.parse("2026-12-28"));
    assertThat(utc).isEqualTo(LocalDate.parse("2026-12-27"));
  }

  @Test
  void utcDateBoundaryDoesNotShiftWhenZoneIsUtc() {
    Clock clock = Clock.fixed(Instant.parse("2026-03-29T00:30:00Z"), ZoneId.of("UTC"));
    assertThat(LocalDate.now(clock.withZone(ZoneId.of("UTC"))))
        .isEqualTo(LocalDate.parse("2026-03-29"));
    assertThat(LocalDate.now(clock.withZone(ZoneId.of("Europe/Istanbul"))))
        .isEqualTo(LocalDate.parse("2026-03-29"));
  }
}
