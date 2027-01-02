package life.awordlater.learning.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.learning.dto.request.NextFlashcardRequest;
import life.awordlater.learning.dto.response.FlashcardResponse;
import life.awordlater.learning.metrics.LearningMetrics;
import life.awordlater.learning.model.CardPurpose;
import life.awordlater.learning.model.LearningMode;
import life.awordlater.learning.policy.LearningLifecyclePolicy;
import life.awordlater.learning.repository.LearningInteractionRepository;
import life.awordlater.learning.repository.LearningSelectionRepository;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FlashcardService {

  private final AccountLockService accountLocks;
  private final EntitlementService entitlements;
  private final LanguagePairService languagePairs;
  private final LearningSelectionRepository selection;
  private final LearningInteractionRepository interactions;
  private final WordRepository words;
  private final VocabularyQueryService queries;
  private final RandomSelectionService randomSelection;
  private final SpacedSelectionService spacedSelection;
  private final StudyRoundService rounds;
  private final LearningMetrics metrics;
  private final Clock clock;

  public FlashcardService(
      AccountLockService accountLocks,
      EntitlementService entitlements,
      LanguagePairService languagePairs,
      LearningSelectionRepository selection,
      LearningInteractionRepository interactions,
      WordRepository words,
      VocabularyQueryService queries,
      RandomSelectionService randomSelection,
      SpacedSelectionService spacedSelection,
      StudyRoundService rounds,
      LearningMetrics metrics,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.entitlements = entitlements;
    this.languagePairs = languagePairs;
    this.selection = selection;
    this.interactions = interactions;
    this.words = words;
    this.queries = queries;
    this.randomSelection = randomSelection;
    this.spacedSelection = spacedSelection;
    this.rounds = rounds;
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
      RandomSelectionService.Candidate selected = randomSelection.select(account.id(), scope, now);
      if (selected == null) {
        return empty(emptyReason(account.id()), mode);
      }
      return persistDelivery(
          account,
          membership,
          request.requestId(),
          selected.wordId(),
          selected.roundId(),
          mode,
          CardPurpose.STANDARD,
          null,
          now,
          started);
    }
    SpacedSelectionService.Selection selected =
        spacedSelection.select(account.id(), membership, scope, now);
    if (!selected.delivered()) {
      metrics.noDue();
      metrics.recordSelection(System.nanoTime() - started);
      Instant exposed =
          membership.hasFeature(Feature.SPACED_REPETITION) ? selected.earliestNextReview() : null;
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
          exposed,
          CardPurpose.STANDARD.name());
    }
    return persistDelivery(
        account,
        membership,
        request.requestId(),
        selected.wordId(),
        selected.roundId(),
        LearningMode.SPACED_REPETITION,
        selected.purpose(),
        selected.nextReviewAt(),
        now,
        started);
  }

  private FlashcardResponse persistDelivery(
      AccountPrincipal account,
      MembershipSnapshot membership,
      UUID requestId,
      UUID wordId,
      UUID roundId,
      LearningMode mode,
      CardPurpose purpose,
      Instant nextReview,
      Instant now,
      long started) {
    WordEntity word =
        words
            .findByIdAndOwnerId(wordId, account.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    UUID interactionId = UUID.randomUUID();
    boolean inserted =
        interactions.insert(
            interactionId,
            account.id(),
            requestId,
            wordId,
            mode.name(),
            now,
            word.getContentRevision(),
            purpose.name(),
            nextReview,
            word.getLearningRevision());
    if (!inserted) {
      var existing =
          interactions
              .findByRequest(account.id(), requestId)
              .orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT));
      if (!existing.mode().equals(mode.name())) {
        throw new BusinessException(ErrorCode.LEARNING_REQUEST_CONFLICT);
      }
      return replayDelivery(account, membership, existing, mode);
    }
    rounds.markSelected(roundId, wordId, now);
    rounds.rememberPrevious(account.id(), mode, wordId);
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
    if (LearningLifecyclePolicy.unverifiedDelivery(interaction.deliveryVerified())
        || LearningLifecyclePolicy.contentChanged(
            interaction.contentRevision(), word.getContentRevision())) {
      throw new BusinessException(ErrorCode.LEARNING_CONTENT_CHANGED);
    }
    return deliver(
        account,
        membership,
        interaction.id(),
        word,
        mode,
        interaction.deliveredNextReviewAt(),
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
