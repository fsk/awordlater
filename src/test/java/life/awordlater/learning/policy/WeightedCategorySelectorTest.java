package life.awordlater.learning.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumMap;
import java.util.Map;
import life.awordlater.learning.model.AdaptiveProfile;
import life.awordlater.learning.model.LearningCategory;
import org.junit.jupiter.api.Test;

class WeightedCategorySelectorTest {

  @Test
  void singleAvailableCategoryIsAlwaysSelected() {
    var availability = new WeightedCategorySelector.Availability(false, false, true, false);
    var state = WeightedCategorySelector.State.zero();
    for (int i = 0; i < 20; i++) {
      var selection =
          WeightedCategorySelector.select(
              state, availability, AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.NORMAL));
      assertThat(selection.category()).isEqualTo(LearningCategory.NEW_WORD);
      state = selection.state();
    }
  }

  @Test
  void emptyCategoryIsRedistributedAndDoesNotStarveAvailableOnes() {
    Map<LearningCategory, Integer> counts = new EnumMap<>(LearningCategory.class);
    var state = WeightedCategorySelector.State.zero();
    var availability = new WeightedCategorySelector.Availability(true, true, true, false);
    for (int i = 0; i < 1000; i++) {
      var selection =
          WeightedCategorySelector.select(
              state, availability, AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.NORMAL));
      counts.merge(selection.category(), 1, Integer::sum);
      state = selection.state();
    }
    assertThat(counts.get(LearningCategory.FAILED_RETRY)).isBetween(250, 350);
    assertThat(counts.get(LearningCategory.DUE_REVIEW)).isBetween(350, 450);
    assertThat(counts.get(LearningCategory.NEW_WORD)).isBetween(250, 350);
    assertThat(counts.get(LearningCategory.RETENTION_REVIEW)).isNull();
  }

  @Test
  void fairnessHoldsOverTenThousandSelections() {
    Map<LearningCategory, Integer> counts = new EnumMap<>(LearningCategory.class);
    var state = WeightedCategorySelector.State.zero();
    var availability = new WeightedCategorySelector.Availability(true, true, true, true);
    for (int i = 0; i < 10_000; i++) {
      var selection =
          WeightedCategorySelector.select(
              state, availability, AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.NORMAL));
      counts.merge(selection.category(), 1, Integer::sum);
      state = selection.state();
    }
    assertThat(counts.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(10_000);
    assertThat(counts.get(LearningCategory.FAILED_RETRY)).isGreaterThan(2000);
    assertThat(counts.get(LearningCategory.NEW_WORD)).isGreaterThan(2000);
    assertThat(counts.get(LearningCategory.DUE_REVIEW)).isGreaterThan(1000);
    assertThat(counts.get(LearningCategory.RETENTION_REVIEW)).isGreaterThan(1000);
  }

  @Test
  void fairnessHoldsOverOneHundredAndOneThousandSelections() {
    for (int total : new int[] {100, 1_000}) {
      Map<LearningCategory, Integer> counts = new EnumMap<>(LearningCategory.class);
      var state = WeightedCategorySelector.State.zero();
      var availability = new WeightedCategorySelector.Availability(true, true, true, false);
      for (int i = 0; i < total; i++) {
        var selection =
            WeightedCategorySelector.select(
                state, availability, AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.NORMAL));
        counts.merge(selection.category(), 1, Integer::sum);
        state = selection.state();
      }
      assertThat(counts.get(LearningCategory.FAILED_RETRY)).isGreaterThan(total / 10);
      assertThat(counts.get(LearningCategory.DUE_REVIEW)).isGreaterThan(total / 10);
      assertThat(counts.get(LearningCategory.NEW_WORD)).isGreaterThan(total / 10);
    }
  }

  @Test
  void newUserProfileSelectsOnlyNewWordsWhenAvailable() {
    var availability = new WeightedCategorySelector.Availability(true, true, true, false);
    var selection =
        WeightedCategorySelector.select(
            WeightedCategorySelector.State.zero(),
            availability,
            AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.NEW_USER));
    assertThat(selection.category()).isEqualTo(LearningCategory.NEW_WORD);
  }

  @Test
  void emptyAvailabilityReturnsNoCategory() {
    var selection =
        WeightedCategorySelector.select(
            WeightedCategorySelector.State.zero(),
            new WeightedCategorySelector.Availability(false, false, false, false),
            AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.NORMAL));
    assertThat(selection.category()).isNull();
  }

  @Test
  void higherCurrentScoreWinsOverALowerScore() {
    var selection =
        WeightedCategorySelector.select(
            WeightedCategorySelector.State.zero(),
            new WeightedCategorySelector.Availability(true, true, true, false),
            AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.NORMAL));
    assertThat(selection.category()).isEqualTo(LearningCategory.DUE_REVIEW);
  }

  @Test
  void equalScoresPreferTheLowerOrdinalCategory() {
    var selection =
        WeightedCategorySelector.select(
            WeightedCategorySelector.State.zero(),
            new WeightedCategorySelector.Availability(true, false, true, false),
            new AdaptiveLearningProfilePolicy.Weights(10, 0, 10, 0));
    assertThat(selection.category()).isEqualTo(LearningCategory.FAILED_RETRY);
  }

  @Test
  void zeroWeightAvailableCategoriesStillRotateAfterRedistribution() {
    Map<LearningCategory, Integer> counts = new EnumMap<>(LearningCategory.class);
    var state = WeightedCategorySelector.State.zero();
    var availability = new WeightedCategorySelector.Availability(true, true, false, false);
    for (int i = 0; i < 10; i++) {
      var selection =
          WeightedCategorySelector.select(
              state, availability, AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.NEW_USER));
      counts.merge(selection.category(), 1, Integer::sum);
      state = selection.state();
    }
    assertThat(counts.get(LearningCategory.FAILED_RETRY)).isEqualTo(5);
    assertThat(counts.get(LearningCategory.DUE_REVIEW)).isEqualTo(5);
  }

  @Test
  void newlyAvailableCategoryIsSelectedWithoutWaitingForDebtReset() {
    var state = new WeightedCategorySelector.State(100, 100, 100, 0);
    var selection =
        WeightedCategorySelector.select(
            state,
            new WeightedCategorySelector.Availability(false, false, false, true),
            AdaptiveLearningProfilePolicy.weights(AdaptiveProfile.NORMAL));
    assertThat(selection.category()).isEqualTo(LearningCategory.RETENTION_REVIEW);
  }
}
