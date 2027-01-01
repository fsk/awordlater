package life.awordlater.learning.policy;

public final class LearnedSuggestionPolicy {

  public static final int REQUIRED_DISTINCT_DAYS = 5;

  private LearnedSuggestionPolicy() {}

  public static boolean suggested(int distinctObjectiveDays, boolean learned) {
    return !learned && distinctObjectiveDays >= REQUIRED_DISTINCT_DAYS;
  }
}
