package life.awordlater.subscription.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RenewalCommandTest {

  @Test
  void fingerprintIsStableForTheSameLogicalCommand() {
    UUID ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    Instant start = Instant.parse("2026-02-15T12:00:00Z");
    Instant end = Instant.parse("2026-03-15T12:00:00Z");
    RenewalCommand first =
        new RenewalCommand(
            ownerId,
            "rc-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            start,
            end,
            SubscriptionPlan.MONTHLY);
    RenewalCommand replay =
        new RenewalCommand(
            ownerId,
            "rc-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            start,
            end,
            SubscriptionPlan.MONTHLY);
    RenewalCommand changed =
        new RenewalCommand(
            ownerId,
            "rc-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            start,
            end.plusSeconds(1),
            SubscriptionPlan.MONTHLY);

    assertThat(first.fingerprint()).isEqualTo(replay.fingerprint());
    assertThat(first.fingerprint()).isNotEqualTo(changed.fingerprint());
  }

  @Test
  void lifetimeAndInvertedPeriodsAreRejected() {
    UUID ownerId = UUID.randomUUID();
    Instant start = Instant.parse("2026-02-15T12:00:00Z");
    assertThatThrownBy(
            () ->
                new RenewalCommand(
                    ownerId,
                    "rc-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                    start,
                    start.plusSeconds(10),
                    SubscriptionPlan.LIFETIME))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new RenewalCommand(
                    ownerId,
                    "rc-cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc",
                    start,
                    start,
                    SubscriptionPlan.MONTHLY))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
