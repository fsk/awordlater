package life.awordlater.learning.policy;

import life.awordlater.learning.model.AdaptiveProfile;

public final class AdaptiveLearningProfilePolicy {

  public static final String SELECTION_VERSION = "2";
  public static final int HISTORY_WINDOW = 50;
  public static final int MIN_ASSESSMENTS = 10;
  public static final int HIGH_FAILURE_PERCENT = 60;
  public static final int HIGH_SUCCESS_PERCENT = 90;
  public static final int BACKLOG_MINIMUM = 20;

  private AdaptiveLearningProfilePolicy() {}

  public static AdaptiveProfile select(
      boolean establishedProgress, int dueReviews, int recentAssessments, int recentSuccesses) {
    if (recentAssessments < 0
        || recentSuccesses < 0
        || recentSuccesses > recentAssessments
        || dueReviews < 0) {
      throw new IllegalArgumentException("profileInputs");
    }
    if (!establishedProgress && dueReviews == 0) {
      return AdaptiveProfile.NEW_USER;
    }
    if (recentAssessments >= MIN_ASSESSMENTS
        && recentSuccesses * 100 < recentAssessments * HIGH_FAILURE_PERCENT) {
      return AdaptiveProfile.HIGH_FAILURE;
    }
    if (dueReviews >= BACKLOG_MINIMUM
        && dueReviews >= Math.max(MIN_ASSESSMENTS, recentAssessments)) {
      return AdaptiveProfile.REVIEW_BACKLOG;
    }
    if (recentAssessments >= MIN_ASSESSMENTS
        && recentSuccesses * 100 >= recentAssessments * HIGH_SUCCESS_PERCENT) {
      return AdaptiveProfile.HIGH_SUCCESS;
    }
    return AdaptiveProfile.NORMAL;
  }

  public static Weights weights(AdaptiveProfile profile) {
    return switch (profile) {
      case NEW_USER -> new Weights(0, 0, 100, 0);
      case NORMAL -> new Weights(30, 40, 30, 0);
      case HIGH_FAILURE -> new Weights(50, 30, 20, 0);
      case REVIEW_BACKLOG -> new Weights(20, 60, 20, 0);
      case HIGH_SUCCESS -> new Weights(10, 40, 50, 0);
    };
  }

  public record Weights(int failed, int review, int newWords, int retention) {
    public Weights withRetentionShare() {
      if (review == 0) {
        return new Weights(failed, 0, newWords, 0);
      }
      int retentionShare = Math.max(1, review / 2);
      int ordinary = review - retentionShare;
      return new Weights(failed, ordinary, newWords, retentionShare);
    }
  }
}
