package life.awordlater.subscription.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MembershipEvaluationTest {

  @Test
  void requireOwnerRejectsADifferentAccount() {
    UUID owner = UUID.randomUUID();
    MembershipEvaluation evaluation =
        new MembershipEvaluation(
            owner, Instant.parse("2026-12-31T00:00:00Z"), MembershipSnapshot.free(freeLimits()));
    evaluation.requireOwner(owner);
    assertThatThrownBy(() -> evaluation.requireOwner(UUID.randomUUID()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(evaluation.ownerId()).isEqualTo(owner);
  }

  private static MembershipLimits freeLimits() {
    return new MembershipLimits(
        UsageLimit.limited(10),
        UsageLimit.limited(10),
        UsageLimit.limited(0),
        UsageLimit.limited(1),
        UsageLimit.limited(1),
        UsageLimit.limited(1),
        List.of(10),
        10);
  }
}
