package life.awordlater.learning.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import life.awordlater.learning.model.AdaptiveProfile;
import org.junit.jupiter.api.Test;

class AdaptiveLearningProfilePolicyTest {

  @Test
  void emptyHistoryWithoutProgressIsNewUser() {
    assertThat(AdaptiveLearningProfilePolicy.select(false, 0, 0, 0))
        .isEqualTo(AdaptiveProfile.NEW_USER);
  }

  @Test
  void newUserAppliesWhenNoProgressAndNoDueReviews() {
    assertThat(AdaptiveLearningProfilePolicy.select(false, 0, 0, 0))
        .isEqualTo(AdaptiveProfile.NEW_USER);
  }

  @Test
  void insufficientHistoryUsesNormalUnlessBacklog() {
    assertThat(AdaptiveLearningProfilePolicy.select(true, 0, 9, 9))
        .isEqualTo(AdaptiveProfile.NORMAL);
    assertThat(AdaptiveLearningProfilePolicy.select(true, 20, 9, 0))
        .isEqualTo(AdaptiveProfile.REVIEW_BACKLOG);
  }

  @Test
  void highFailureBeatsBacklogAndHighSuccess() {
    assertThat(AdaptiveLearningProfilePolicy.select(true, 25, 10, 5))
        .isEqualTo(AdaptiveProfile.HIGH_FAILURE);
    assertThat(AdaptiveLearningProfilePolicy.select(true, 0, 10, 6))
        .isEqualTo(AdaptiveProfile.NORMAL);
    assertThat(AdaptiveLearningProfilePolicy.select(true, 0, 10, 9))
        .isEqualTo(AdaptiveProfile.HIGH_SUCCESS);
  }

  @Test
  void thresholdBoundariesAreExact() {
    assertThat(AdaptiveLearningProfilePolicy.select(true, 0, 10, 5))
        .isEqualTo(AdaptiveProfile.HIGH_FAILURE);
    assertThat(AdaptiveLearningProfilePolicy.select(true, 0, 10, 6))
        .isEqualTo(AdaptiveProfile.NORMAL);
    assertThat(AdaptiveLearningProfilePolicy.select(true, 19, 10, 9))
        .isEqualTo(AdaptiveProfile.HIGH_SUCCESS);
    assertThat(AdaptiveLearningProfilePolicy.select(true, 20, 10, 9))
        .isEqualTo(AdaptiveProfile.REVIEW_BACKLOG);
    assertThat(AdaptiveLearningProfilePolicy.select(true, 20, 20, 18))
        .isEqualTo(AdaptiveProfile.REVIEW_BACKLOG);
  }

  @Test
  void weightsMatchTheApprovedBaseline() {
    assertThat(AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.NEW_USER))
        .isEqualTo(new AdaptiveLearningProfilePolicy.Weights(0, 0, 100, 0));
    assertThat(AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.NORMAL))
        .isEqualTo(new AdaptiveLearningProfilePolicy.Weights(30, 40, 30, 0));
    assertThat(AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.HIGH_FAILURE))
        .isEqualTo(new AdaptiveLearningProfilePolicy.Weights(50, 30, 20, 0));
    assertThat(AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.REVIEW_BACKLOG))
        .isEqualTo(new AdaptiveLearningProfilePolicy.Weights(20, 60, 20, 0));
    assertThat(AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.HIGH_SUCCESS))
        .isEqualTo(new AdaptiveLearningProfilePolicy.Weights(10, 40, 50, 0));
  }

  @Test
  void invalidInputsAreRejected() {
    assertThatThrownBy(() -> AdaptiveLearningProfilePolicy.select(true, -1, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
