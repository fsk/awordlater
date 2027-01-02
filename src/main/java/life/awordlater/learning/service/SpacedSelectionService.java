package life.awordlater.learning.service;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.learning.metrics.LearningMetrics;
import life.awordlater.learning.model.AdaptiveProfile;
import life.awordlater.learning.model.CardPurpose;
import life.awordlater.learning.model.LearningCategory;
import life.awordlater.learning.model.LearningMode;
import life.awordlater.learning.policy.AdaptiveLearningProfilePolicy;
import life.awordlater.learning.policy.WeightedCategorySelector;
import life.awordlater.learning.repository.LearningSelectionRepository;
import life.awordlater.learning.repository.LearningSelectionStateRepository;
import life.awordlater.learning.repository.StudyRoundRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.model.Feature;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.word.service.LanguagePairService;
import org.springframework.stereotype.Service;

@Service
public class SpacedSelectionService {

  private final StudyRoundService rounds;
  private final LearningSelectionRepository selection;
  private final LearningSelectionStateRepository selectionState;
  private final LearningMetrics metrics;

  public SpacedSelectionService(
      StudyRoundService rounds,
      LearningSelectionRepository selection,
      LearningSelectionStateRepository selectionState,
      LearningMetrics metrics) {
    this.rounds = rounds;
    this.selection = selection;
    this.selectionState = selectionState;
    this.metrics = metrics;
  }

  public Selection select(
      UUID ownerId,
      MembershipSnapshot membership,
      LanguagePairService.AccessScope scope,
      Instant now) {
    boolean premiumRetention = membership.hasFeature(Feature.SPACED_REPETITION);
    StudyRoundRepository.RoundRow round =
        rounds.sync(ownerId, LearningMode.SPACED_REPETITION, scope, true, now);
    Availability available = availability(round, ownerId, scope, now, premiumRetention);
    if (!available.any()) {
      if (selection.currentlySelectableAnywhere(
          ownerId,
          now,
          scope.premium(),
          scope.selectionRequired(),
          scope.sourceLanguage(),
          scope.targetLanguage(),
          premiumRetention)) {
        round =
            rounds.rollover(
                ownerId, LearningMode.SPACED_REPETITION, scope, true, now, round.previousWordId());
        available = availability(round, ownerId, scope, now, premiumRetention);
      }
    }
    if (!available.any()) {
      return Selection.none(
          selection
              .earliestNextReview(
                  ownerId,
                  scope.premium(),
                  scope.selectionRequired(),
                  scope.sourceLanguage(),
                  scope.targetLanguage())
              .orElse(null));
    }
    var window = selectionState.recentWindow(ownerId);
    int dueReviews =
        selection.dueReviewCount(
            ownerId,
            now,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
    AdaptiveProfile profile =
        AdaptiveLearningProfilePolicy.select(
            selection.establishedProgress(ownerId),
            dueReviews,
            window.assessments(),
            window.successes());
    var stored = selectionState.find(ownerId);
    WeightedCategorySelector.State current =
        stored
            .map(LearningSelectionStateRepository.StateRow::state)
            .orElse(WeightedCategorySelector.State.zero());
    if (stored.isPresent() && !stored.get().profile().equals(profile.name())) {
      current = WeightedCategorySelector.State.zero();
    }
    var chosen =
        WeightedCategorySelector.select(
            current,
            new WeightedCategorySelector.Availability(
                available.failed(), available.review(), available.fresh(), available.retention()),
            AdaptiveLearningProfilePolicy.weights(profile));
    LearningSelectionRepository.DueWord due =
        pickCategory(chosen.category(), round, ownerId, scope, now);
    if (due == null) {
      throw new BusinessException(ErrorCode.CONFLICT);
    }
    selectionState.upsert(
        ownerId,
        profile.name(),
        chosen.state(),
        window.assessments(),
        window.successes(),
        AdaptiveLearningProfilePolicy.SELECTION_VERSION,
        now);
    CardPurpose purpose =
        chosen.category() == LearningCategory.RETENTION_REVIEW
            ? CardPurpose.RETENTION
            : CardPurpose.STANDARD;
    metrics.spacedDue();
    metrics.selected(
        LearningMode.SPACED_REPETITION.name(), chosen.category().name(), profile.name());
    return new Selection(due.wordId(), due.nextReviewAt(), purpose, null, round.roundId());
  }

  private Availability availability(
      StudyRoundRepository.RoundRow round,
      UUID ownerId,
      LanguagePairService.AccessScope scope,
      Instant now,
      boolean premiumRetention) {
    boolean failed =
        selection.hasFailedRetry(
            round.roundId(),
            ownerId,
            now,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
    boolean review =
        selection.hasDueReview(
                round.roundId(),
                ownerId,
                now,
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage())
            || selection.hasReactivation(
                round.roundId(),
                ownerId,
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage());
    boolean fresh =
        selection.hasNewWord(
            round.roundId(),
            ownerId,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
    boolean retention =
        premiumRetention
            && selection.hasRetention(
                round.roundId(),
                ownerId,
                now,
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage());
    return new Availability(failed, review, fresh, retention);
  }

  private LearningSelectionRepository.DueWord pickCategory(
      LearningCategory category,
      StudyRoundRepository.RoundRow round,
      UUID ownerId,
      LanguagePairService.AccessScope scope,
      Instant now) {
    return switch (category) {
      case FAILED_RETRY ->
          selection
              .pickFailed(
                  round.roundId(),
                  ownerId,
                  now,
                  scope.premium(),
                  scope.selectionRequired(),
                  scope.sourceLanguage(),
                  scope.targetLanguage())
              .orElse(null);
      case DUE_REVIEW ->
          selection
              .pickDueReview(
                  round.roundId(),
                  ownerId,
                  now,
                  scope.premium(),
                  scope.selectionRequired(),
                  scope.sourceLanguage(),
                  scope.targetLanguage())
              .orElse(null);
      case NEW_WORD ->
          selection
              .pickNew(
                  round.roundId(),
                  ownerId,
                  scope.premium(),
                  scope.selectionRequired(),
                  scope.sourceLanguage(),
                  scope.targetLanguage())
              .orElse(null);
      case RETENTION_REVIEW ->
          selection
              .pickRetention(
                  round.roundId(),
                  ownerId,
                  now,
                  scope.premium(),
                  scope.selectionRequired(),
                  scope.sourceLanguage(),
                  scope.targetLanguage())
              .orElse(null);
    };
  }

  public record Selection(
      UUID wordId,
      Instant nextReviewAt,
      CardPurpose purpose,
      Instant earliestNextReview,
      UUID roundId) {
    static Selection none(Instant earliest) {
      return new Selection(null, earliest, CardPurpose.STANDARD, earliest, null);
    }

    public boolean delivered() {
      return wordId != null;
    }
  }

  private record Availability(boolean failed, boolean review, boolean fresh, boolean retention) {
    boolean any() {
      return failed || review || fresh || retention;
    }
  }
}
