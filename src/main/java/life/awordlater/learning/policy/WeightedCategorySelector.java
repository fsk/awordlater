package life.awordlater.learning.policy;

import java.util.EnumMap;
import java.util.Map;
import life.awordlater.learning.model.LearningCategory;

public final class WeightedCategorySelector {

  private WeightedCategorySelector() {}

  public static Selection select(
      State state, Availability availability, AdaptiveLearningProfilePolicy.Weights weights) {
    Map<LearningCategory, Integer> effective = effectiveWeights(availability, weights);
    if (effective.isEmpty()) {
      return new Selection(null, state);
    }
    EnumMap<LearningCategory, Integer> current = state.copyCurrent();
    int total = 0;
    LearningCategory best = null;
    int bestScore = Integer.MIN_VALUE;
    for (LearningCategory category : LearningCategory.values()) {
      Integer weight = effective.get(category);
      if (weight == null) {
        current.put(category, 0);
        continue;
      }
      int next = current.getOrDefault(category, 0) + weight;
      current.put(category, next);
      total += weight;
      if (best == null
          || next > bestScore
          || (next == bestScore && category.ordinal() < best.ordinal())) {
        best = category;
        bestScore = next;
      }
    }
    current.put(best, current.get(best) - total);
    return new Selection(best, State.from(current));
  }

  static Map<LearningCategory, Integer> effectiveWeights(
      Availability availability, AdaptiveLearningProfilePolicy.Weights weights) {
    AdaptiveLearningProfilePolicy.Weights split =
        availability.retention() ? weights.withRetentionShare() : weights;
    EnumMap<LearningCategory, Integer> effective = new EnumMap<>(LearningCategory.class);
    putIfAvailable(effective, LearningCategory.FAILED_RETRY, availability.failed(), split.failed());
    putIfAvailable(effective, LearningCategory.DUE_REVIEW, availability.review(), split.review());
    putIfAvailable(effective, LearningCategory.NEW_WORD, availability.newWords(), split.newWords());
    putIfAvailable(
        effective, LearningCategory.RETENTION_REVIEW, availability.retention(), split.retention());
    if (effective.isEmpty()) {
      return effective;
    }
    int sum = effective.values().stream().mapToInt(Integer::intValue).sum();
    if (sum > 0) {
      return effective;
    }
    for (LearningCategory category : effective.keySet()) {
      effective.put(category, 1);
    }
    return effective;
  }

  private static void putIfAvailable(
      Map<LearningCategory, Integer> target,
      LearningCategory category,
      boolean available,
      int weight) {
    if (available) {
      target.put(category, Math.max(weight, 0));
    }
  }

  public record Availability(boolean failed, boolean review, boolean newWords, boolean retention) {}

  public record State(int failed, int review, int newWords, int retention) {
    public static State zero() {
      return new State(0, 0, 0, 0);
    }

    EnumMap<LearningCategory, Integer> copyCurrent() {
      EnumMap<LearningCategory, Integer> current = new EnumMap<>(LearningCategory.class);
      current.put(LearningCategory.FAILED_RETRY, failed);
      current.put(LearningCategory.DUE_REVIEW, review);
      current.put(LearningCategory.NEW_WORD, newWords);
      current.put(LearningCategory.RETENTION_REVIEW, retention);
      return current;
    }

    static State from(Map<LearningCategory, Integer> current) {
      return new State(
          current.getOrDefault(LearningCategory.FAILED_RETRY, 0),
          current.getOrDefault(LearningCategory.DUE_REVIEW, 0),
          current.getOrDefault(LearningCategory.NEW_WORD, 0),
          current.getOrDefault(LearningCategory.RETENTION_REVIEW, 0));
    }
  }

  public record Selection(LearningCategory category, State state) {}
}
