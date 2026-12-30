package life.awordlater.subscription.model;

import java.util.Set;

public enum Feature {
  AI_WORD_COMPLETION,
  OFFLINE_STUDY,
  OFFLINE_SYNC,
  SPACED_REPETITION,
  PERSISTENT_NOTIFICATIONS,
  CUSTOM_CHALLENGE_TARGET;

  public static final Set<Feature> PREMIUM_ONLY =
      Set.of(
          AI_WORD_COMPLETION,
          OFFLINE_STUDY,
          OFFLINE_SYNC,
          SPACED_REPETITION,
          PERSISTENT_NOTIFICATIONS,
          CUSTOM_CHALLENGE_TARGET);
}
