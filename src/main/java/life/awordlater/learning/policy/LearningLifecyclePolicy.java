package life.awordlater.learning.policy;

public final class LearningLifecyclePolicy {

  private LearningLifecyclePolicy() {}

  public static boolean contentChanged(long deliveredRevision, long currentRevision) {
    return deliveredRevision != currentRevision;
  }

  public static boolean learningStateChanged(long deliveredRevision, long currentRevision) {
    return deliveredRevision != currentRevision;
  }

  public static boolean unverifiedDelivery(boolean deliveryVerified) {
    return !deliveryVerified;
  }

  public static boolean staleUnassessed(
      boolean assessed,
      boolean deliveryVerified,
      long deliveredContentRevision,
      long currentContentRevision,
      long deliveredLearningRevision,
      long currentLearningRevision) {
    if (assessed) {
      return false;
    }
    return unverifiedDelivery(deliveryVerified)
        || contentChanged(deliveredContentRevision, currentContentRevision)
        || learningStateChanged(deliveredLearningRevision, currentLearningRevision);
  }
}
