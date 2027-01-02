package life.awordlater.learning.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.learning.dto.request.NextFlashcardRequest;
import life.awordlater.learning.dto.response.FlashcardResponse;
import life.awordlater.learning.metrics.LearningMetrics;
import life.awordlater.learning.model.AdaptiveProfile;
import life.awordlater.learning.model.CardPurpose;
import life.awordlater.learning.model.LearningCategory;
import life.awordlater.learning.model.LearningMode;
import life.awordlater.learning.policy.AdaptiveLearningProfilePolicy;
import life.awordlater.learning.policy.WeightedCategorySelector;
import life.awordlater.learning.repository.LearningInteractionRepository;
import life.awordlater.learning.repository.LearningSelectionRepository;
import life.awordlater.learning.repository.LearningSelectionStateRepository;
import life.awordlater.learning.repository.StudyRoundRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.Feature;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.word.dto.response.VocabularyWordResponse;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.LanguagePairService;
import life.awordlater.word.service.VocabularyQueryService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FlashcardService {

  private final AccountLockService accountLocks;
  private final EntitlementService entitlements;
  private final LanguagePairService languagePairs;
  private final LearningSelectionRepository selection;
  private final StudyRoundRepository rounds;
  private final LearningInteractionRepository interactions;
  private final LearningSelectionStateRepository selectionState;
  private final WordRepository words;
  private final VocabularyQueryService queries;
  private final LearningMetrics metrics;
  private final Clock clock;

  public FlashcardService(
      AccountLockService accountLocks,
      EntitlementService entitlements,
      LanguagePairService languagePairs,
      LearningSelectionRepository selection,
      StudyRoundRepository rounds,
      LearningInteractionRepository interactions,
      LearningSelectionStateRepository selectionState,
      WordRepository words,
      VocabularyQueryService queries,
      LearningMetrics metrics,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.entitlements = entitlements;
    this.languagePairs = languagePairs;
    this.selection = selection;
    this.rounds = rounds;
    this.interactions = interactions;
    this.selectionState = selectionState;
    this.words = words;
    this.queries = queries;
    this.metrics = metrics;
    this.clock = clock;
  }

  @Transactional
  public FlashcardResponse next(AccountPrincipal account, NextFlashcardRequest request) {
    long started = System.nanoTime();
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    LearningMode mode = parseMode(request.mode());
    if (mode == LearningMode.SPACED_REPETITION
        && !membership.hasFeature(Feature.SPACED_REPETITION)) {
      throw new BusinessException(ErrorCode.LEARNING_PREMIUM_REQUIRED);
    }
    var replay = interactions.findByRequest(account.id(), request.requestId());
    if (replay.isPresent()) {
      if (!replay.get().mode().equals(mode.name())) {
        throw new BusinessException(ErrorCode.LEARNING_REQUEST_CONFLICT);
      }
      return replayDelivery(account, membership, replay.get(), mode);
    }
    LanguagePairService.AccessScope scope = languagePairs.accessScope(account.id(), membership);
    if (scope.selectionRequired()) {
      return empty("LANGUAGE_SELECTION_REQUIRED", mode);
    }
    if (mode == LearningMode.RANDOM) {
      UUID wordId = selectRandom(account.id(), scope, now);
      if (wordId == null) {
        return empty(emptyReason(account.id()), mode);
      }
      return persistDelivery(
          account,
          membership,
          request.requestId(),
          wordId,
          mode,
          CardPurpose.STANDARD,
          null,
          started);
    }
    return selectSpaced(account, membership, scope, request.requestId(), now, started);
  }

  private FlashcardResponse selectSpaced(
      AccountPrincipal account,
      MembershipSnapshot membership,
      LanguagePairService.AccessScope scope,
      UUID requestId,
      Instant now,
      long started) {
    StudyRoundRepository.RoundRow round =
        syncRound(account.id(), LearningMode.SPACED_REPETITION, scope, true, now);
    boolean failed =
        selection.hasFailedRetry(
            round.roundId(),
            account.id(),
            now,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
    boolean review =
        selection.hasDueReview(
            round.roundId(),
            account.id(),
            now,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
    boolean fresh =
        selection.hasNewWord(
            round.roundId(),
            account.id(),
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
    boolean retention =
        membership.hasFeature(Feature.SPACED_REPETITION)
            && selection.hasRetention(
                round.roundId(),
                account.id(),
                now,
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage());
    if (!failed && !review && !fresh && !retention) {
      if (selection.unselectedSpacedEligible(
              round.roundId(),
              account.id(),
              scope.premium(),
              scope.selectionRequired(),
              scope.sourceLanguage(),
              scope.targetLanguage())
          == 0) {
        round = rounds.start(account.id(), LearningMode.SPACED_REPETITION.name(), now);
        selection.insertEligibleRoundWords(
            account.id(),
            round.roundId(),
            Instant.EPOCH,
            true,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
        rounds.markSynced(
            account.id(),
            LearningMode.SPACED_REPETITION.name(),
            now,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
        failed =
            selection.hasFailedRetry(
                round.roundId(),
                account.id(),
                now,
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage());
        review =
            selection.hasDueReview(
                round.roundId(),
                account.id(),
                now,
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage());
        fresh =
            selection.hasNewWord(
                round.roundId(),
                account.id(),
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage());
        retention =
            selection.hasRetention(
                round.roundId(),
                account.id(),
                now,
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage());
      }
    }
    if (!failed && !review && !fresh && !retention) {
      Instant nextReview =
          selection
              .earliestNextReview(
                  account.id(),
                  scope.premium(),
                  scope.selectionRequired(),
                  scope.sourceLanguage(),
                  scope.targetLanguage())
              .orElse(null);
      metrics.noDue();
      metrics.recordSelection(System.nanoTime() - started);
      return new FlashcardResponse(
          "NO_DUE",
          "NO_DUE_CARDS",
          null,
          null,
          LearningMode.SPACED_REPETITION.name(),
          null,
          null,
          null,
          null,
          null,
          nextReview,
          CardPurpose.STANDARD.name());
    }
    var window = selectionState.recentWindow(account.id());
    int dueReviews =
        selection.dueReviewCount(
            account.id(),
            now,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
    AdaptiveProfile profile =
        AdaptiveLearningProfilePolicy.select(
            selection.establishedProgress(account.id()),
            dueReviews,
            window.assessments(),
            window.successes());
    var stored = selectionState.find(account.id());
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
            new WeightedCategorySelector.Availability(failed, review, fresh, retention),
            AdaptiveLearningProfilePolicy.weights(profile));
    LearningSelectionRepository.DueWord due =
        pickCategory(chosen.category(), round, account.id(), scope, now);
    if (due == null) {
      throw new BusinessException(ErrorCode.CONFLICT);
    }
    selectionState.upsert(
        account.id(),
        profile.name(),
        chosen.state(),
        window.assessments(),
        window.successes(),
        AdaptiveLearningProfilePolicy.SELECTION_VERSION,
        now);
    rounds.markSelected(round.roundId(), due.wordId(), now);
    rounds.rememberPrevious(account.id(), LearningMode.SPACED_REPETITION.name(), due.wordId());
    CardPurpose purpose =
        chosen.category() == LearningCategory.RETENTION_REVIEW
            ? CardPurpose.RETENTION
            : CardPurpose.STANDARD;
    metrics.spacedDue();
    metrics.selected(
        LearningMode.SPACED_REPETITION.name(), chosen.category().name(), profile.name());
    return persistDelivery(
        account,
        membership,
        requestId,
        due.wordId(),
        LearningMode.SPACED_REPETITION,
        purpose,
        due.nextReviewAt(),
        started);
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

  private UUID selectRandom(UUID ownerId, LanguagePairService.AccessScope scope, Instant now) {
    StudyRoundRepository.RoundRow round =
        syncRound(ownerId, LearningMode.RANDOM, scope, false, now);
    UUID picked = pickRandom(round, ownerId, scope, false);
    if (picked != null) {
      return picked;
    }
    if (selection.unselectedEligible(
            round.roundId(),
            ownerId,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage())
        > 0) {
      throw new BusinessException(ErrorCode.CONFLICT);
    }
    UUID previous = round.previousWordId();
    round = rounds.start(ownerId, LearningMode.RANDOM.name(), now);
    selection.insertEligibleRoundWords(
        ownerId,
        round.roundId(),
        Instant.EPOCH,
        false,
        scope.premium(),
        scope.selectionRequired(),
        scope.sourceLanguage(),
        scope.targetLanguage());
    rounds.rememberPrevious(ownerId, LearningMode.RANDOM.name(), previous);
    rounds.markSynced(
        ownerId,
        LearningMode.RANDOM.name(),
        now,
        scope.premium(),
        scope.selectionRequired(),
        scope.sourceLanguage(),
        scope.targetLanguage());
    round = rounds.find(ownerId, LearningMode.RANDOM.name()).orElseThrow();
    metrics.cycleCompleted();
    int remaining =
        selection.unselectedEligible(
            round.roundId(),
            ownerId,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
    if (remaining == 0) {
      return null;
    }
    return pickRandom(round, ownerId, scope, remaining >= 2 && previous != null);
  }

  private UUID pickRandom(
      StudyRoundRepository.RoundRow round,
      UUID ownerId,
      LanguagePairService.AccessScope scope,
      boolean avoidPrevious) {
    UUID wordId =
        selection
            .pickRandom(
                round.roundId(),
                ownerId,
                round.previousWordId(),
                avoidPrevious,
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage())
            .orElse(null);
    if (wordId == null) {
      return null;
    }
    rounds.markSelected(round.roundId(), wordId, clock.instant());
    rounds.rememberPrevious(ownerId, LearningMode.RANDOM.name(), wordId);
    return wordId;
  }

  private StudyRoundRepository.RoundRow syncRound(
      UUID ownerId,
      LearningMode mode,
      LanguagePairService.AccessScope scope,
      boolean includeRetention,
      Instant now) {
    StudyRoundRepository.RoundRow round =
        rounds.find(ownerId, mode.name()).orElseGet(() -> rounds.start(ownerId, mode.name(), now));
    Instant watermark =
        rounds.scopeChanged(
                round,
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage())
            ? Instant.EPOCH
            : round.syncedAt();
    selection.insertEligibleRoundWords(
        ownerId,
        round.roundId(),
        watermark,
        includeRetention,
        scope.premium(),
        scope.selectionRequired(),
        scope.sourceLanguage(),
        scope.targetLanguage());
    rounds.markSynced(
        ownerId,
        mode.name(),
        now,
        scope.premium(),
        scope.selectionRequired(),
        scope.sourceLanguage(),
        scope.targetLanguage());
    return rounds.find(ownerId, mode.name()).orElseThrow();
  }

  private FlashcardResponse persistDelivery(
      AccountPrincipal account,
      MembershipSnapshot membership,
      UUID requestId,
      UUID wordId,
      LearningMode mode,
      CardPurpose purpose,
      Instant nextReview,
      long started) {
    WordEntity word =
        words
            .findByIdAndOwnerId(wordId, account.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    UUID interactionId = UUID.randomUUID();
    Instant now = clock.instant();
    try {
      interactions.insert(
          interactionId,
          account.id(),
          requestId,
          wordId,
          mode.name(),
          now,
          word.getContentRevision(),
          purpose.name());
    } catch (DataIntegrityViolationException exception) {
      var existing =
          interactions.findByRequest(account.id(), requestId).orElseThrow(() -> exception);
      if (!existing.mode().equals(mode.name())) {
        throw new BusinessException(ErrorCode.LEARNING_REQUEST_CONFLICT);
      }
      return replayDelivery(account, membership, existing, mode);
    }
    if (mode == LearningMode.RANDOM) {
      metrics.selected(mode.name(), "RANDOM", null);
    }
    metrics.recordSelection(System.nanoTime() - started);
    return deliver(account, membership, interactionId, word, mode, nextReview, purpose);
  }

  private FlashcardResponse replayDelivery(
      AccountPrincipal account,
      MembershipSnapshot membership,
      LearningInteractionRepository.InteractionRow interaction,
      LearningMode mode) {
    WordEntity word =
        words
            .findByIdAndOwnerId(interaction.wordId(), account.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    if (interaction.assessment() == null
        && word.getContentRevision() != interaction.contentRevision()) {
      throw new BusinessException(ErrorCode.LEARNING_CONTENT_CHANGED);
    }
    return deliver(
        account,
        membership,
        interaction.id(),
        word,
        mode,
        null,
        CardPurpose.valueOf(interaction.purpose()));
  }

  private FlashcardResponse deliver(
      AccountPrincipal account,
      MembershipSnapshot membership,
      UUID interactionId,
      WordEntity word,
      LearningMode mode,
      Instant nextReviewAt,
      CardPurpose purpose) {
    if (word.recycled() || !languagePairs.accessible(account.id(), membership, word)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    VocabularyWordResponse card = queries.toResponses(List.of(word)).getFirst();
    Instant exposed = membership.hasFeature(Feature.SPACED_REPETITION) ? nextReviewAt : null;
    return new FlashcardResponse(
        "DELIVERED",
        null,
        interactionId,
        card.id(),
        mode.name(),
        card.word(),
        card.sourceLanguage(),
        card.targetLanguage(),
        card.entryType(),
        card.meanings(),
        exposed,
        purpose.name());
  }

  private FlashcardResponse empty(String reason, LearningMode mode) {
    return new FlashcardResponse(
        "EMPTY",
        reason,
        null,
        null,
        mode.name(),
        null,
        null,
        null,
        null,
        null,
        null,
        CardPurpose.STANDARD.name());
  }

  private String emptyReason(UUID ownerId) {
    if (selection.activeCount(ownerId) == 0) {
      return selection.recycledCount(ownerId) == 0 ? "NO_VOCABULARY" : "ALL_RECYCLED";
    }
    if (selection.learnedActiveCount(ownerId) == selection.activeCount(ownerId)) {
      return "ALL_LEARNED";
    }
    return "NO_ELIGIBLE_WORDS";
  }

  private static LearningMode parseMode(String mode) {
    try {
      return LearningMode.valueOf(mode);
    } catch (RuntimeException exception) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
  }
}
