package life.awordlater.learning.policy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LearnedSuggestionPolicyTest {

  @Test
  void fiveDistinctDaysSuggestWithoutMarkingLearned() {
    assertThat(LearnedSuggestionPolicy.suggested(4, false)).isFalse();
    assertThat(LearnedSuggestionPolicy.suggested(5, false)).isTrue();
    assertThat(LearnedSuggestionPolicy.suggested(5, true)).isFalse();
  }
}
