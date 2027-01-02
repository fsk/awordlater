package life.awordlater.learning.policy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LearningLifecyclePolicyTest {

  @Test
  void assessedInteractionsAreNotRejectedAsStaleDeliveries() {
    assertThat(LearningLifecyclePolicy.staleUnassessed(true, false, 1, 2, 1, 2)).isFalse();
  }

  @Test
  void unverifiedOutstandingDeliveryIsStale() {
    assertThat(LearningLifecyclePolicy.staleUnassessed(false, false, 1, 1, 1, 1)).isTrue();
  }

  @Test
  void contentOrLearningRevisionMismatchIsStale() {
    assertThat(LearningLifecyclePolicy.staleUnassessed(false, true, 1, 2, 4, 4)).isTrue();
    assertThat(LearningLifecyclePolicy.staleUnassessed(false, true, 1, 1, 4, 5)).isTrue();
    assertThat(LearningLifecyclePolicy.staleUnassessed(false, true, 1, 1, 4, 4)).isFalse();
  }
}
