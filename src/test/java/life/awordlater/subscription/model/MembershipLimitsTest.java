package life.awordlater.subscription.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MembershipLimitsTest {

  @Test
  void copiesAllowedTargetsAndRequiresDefaultMembership() {
    List<Integer> targets = new ArrayList<>(List.of(5, 10, 15));
    MembershipLimits limits =
        new MembershipLimits(
            UsageLimit.limited(10),
            UsageLimit.limited(10),
            UsageLimit.limited(0),
            UsageLimit.limited(1),
            UsageLimit.limited(1),
            UsageLimit.limited(1),
            targets,
            10);
    targets.add(20);
    assertThat(limits.allowedChallengeTargets()).containsExactly(5, 10, 15);
    assertThatThrownBy(() -> limits.allowedChallengeTargets().add(30))
        .isInstanceOf(UnsupportedOperationException.class);

    MembershipLimits unitTarget =
        new MembershipLimits(
            UsageLimit.limited(10),
            UsageLimit.limited(10),
            UsageLimit.limited(0),
            UsageLimit.limited(1),
            UsageLimit.limited(1),
            UsageLimit.limited(1),
            List.of(1),
            1);
    assertThat(unitTarget.allowedChallengeTargets()).containsExactly(1);
    assertThat(unitTarget.defaultChallengeTarget()).isEqualTo(1);
  }

  @Test
  void rejectsInvalidChallengeConfiguration() {
    assertThatThrownBy(
            () ->
                new MembershipLimits(
                    UsageLimit.limited(10),
                    UsageLimit.limited(10),
                    UsageLimit.limited(0),
                    UsageLimit.limited(1),
                    UsageLimit.limited(1),
                    UsageLimit.limited(1),
                    List.of(5, 15),
                    10))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new MembershipLimits(
                    UsageLimit.limited(10),
                    UsageLimit.limited(10),
                    UsageLimit.limited(0),
                    UsageLimit.limited(1),
                    UsageLimit.limited(1),
                    UsageLimit.limited(1),
                    List.of(),
                    10))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new MembershipLimits(
                    UsageLimit.limited(10),
                    UsageLimit.limited(10),
                    UsageLimit.limited(0),
                    UsageLimit.limited(1),
                    UsageLimit.limited(1),
                    UsageLimit.limited(1),
                    List.of(0, 10),
                    10))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
