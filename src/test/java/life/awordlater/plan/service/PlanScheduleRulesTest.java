package life.awordlater.plan.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.shared.configuration.properties.PlanProperties;
import org.junit.jupiter.api.Test;

class PlanScheduleRulesTest {

  private static final Instant NOW = Instant.parse("2026-12-27T18:00:00Z");
  private final PlanProperties properties =
      new PlanProperties(1440, Duration.ofSeconds(5), Duration.ofDays(1));

  @Test
  void acceptsStartInsideTheAllowedWindow() {
    PlanRequest request = new PlanRequest(NOW.plusSeconds(60), 12, 10);
    assertThat(isSchedulable(request, NOW)).isTrue();
  }

  @Test
  void rejectsStartOlderThanGracePeriod() {
    PlanRequest request = new PlanRequest(NOW.minusSeconds(6), 12, 10);
    assertThat(isSchedulable(request, NOW)).isFalse();
  }

  @Test
  void rejectsCountGreaterThanMinutes() {
    PlanRequest request = new PlanRequest(NOW.plusSeconds(60), 5, 6);
    assertThat(isSchedulable(request, NOW)).isFalse();
  }

  private boolean isSchedulable(PlanRequest body, Instant now) {
    return !body.start().isBefore(now.minus(properties.startGrace()))
        && !body.start().isAfter(now.plus(properties.startHorizon()))
        && body.count() <= body.minutes()
        && body.minutes() <= properties.maxMinutes();
  }
}
