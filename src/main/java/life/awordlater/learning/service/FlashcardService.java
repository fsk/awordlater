package life.awordlater.learning.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.learning.dto.request.NextFlashcardRequest;
import life.awordlater.learning.dto.response.FlashcardResponse;
import life.awordlater.learning.metrics.LearningMetrics;
import life.awordlater.learning.model.LearningMode;
import life.awordlater.learning.repository.LearningInteractionRepository;
import life.awordlater.learning.repository.LearningSelectionRepository;
import life.awordlater.learning.repository.RandomCycleRepository;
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
  private final RandomCycleRepository cycles;
  private final LearningInteractionRepository interactions;
  private final WordRepository words;
  private final VocabularyQueryService queries;
  private final LearningMetrics metrics;
  private final Clock clock;

  public FlashcardService(
      AccountLockService accountLocks,
      EntitlementService entitlements,
      LanguagePairService languagePairs,
      LearningSelectionRepository selection,
      RandomCycleRepository cycles,
      LearningInteractionRepository interactions,
      WordRepository words,
      VocabularyQueryService queries,
      LearningMetrics metrics,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.entitlements = entitlements;
    this.languagePairs = languagePairs;
    this.selection = selection;
    this.cycles = cycles;
    this.interactions = interactions;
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
      return deliver(account, membership, replay.get().id(), replay.get().wordId(), mode, null);
    }
    LanguagePairService.AccessScope scope = languagePairs.accessScope(account.id(), membership);
    if (scope.selectionRequired()) {
      return empty("LANGUAGE_SELECTION_REQUIRED", mode);
    }
    int eligible =
        selection.eligibleCount(
            account.id(),
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
    if (eligible == 0) {
      return empty(emptyReason(account.id()), mode);
    }
    UUID wordId;
    Instant nextReview = null;
    if (mode == LearningMode.RANDOM) {
      wordId = selectRandom(account.id(), scope, eligible, now);
    } else {
      var due =
          selection.pickSpaced(
              account.id(),
              now,
              scope.premium(),
              scope.selectionRequired(),
              scope.sourceLanguage(),
              scope.targetLanguage());
      if (due.isEmpty()) {
        nextReview =
            selection
                .earliestNextReview(
                    account.id(),
                    scope.premium(),
                    scope.selectionRequired(),
                    scope.sourceLanguage(),
                    scope.targetLanguage())
                .orElse(null);
        metrics.recordSelection(System.nanoTime() - started);
        return new FlashcardResponse(
            "NO_DUE",
            "NO_DUE_CARDS",
            null,
            null,
            mode.name(),
            null,
            null,
            null,
            null,
            null,
            nextReview);
      }
      wordId = due.get().wordId();
      metrics.spacedDue();
    }
    UUID interactionId = UUID.randomUUID();
    try {
      interactions.insert(
          interactionId, account.id(), request.requestId(), wordId, mode.name(), now);
    } catch (DataIntegrityViolationException exception) {
      var existing =
          interactions
              .findByRequest(account.id(), request.requestId())
              .orElseThrow(() -> exception);
      if (!existing.mode().equals(mode.name())) {
        throw new BusinessException(ErrorCode.LEARNING_REQUEST_CONFLICT);
      }
      return deliver(account, membership, existing.id(), existing.wordId(), mode, null);
    }
    metrics.selected();
    metrics.recordSelection(System.nanoTime() - started);
    return deliver(account, membership, interactionId, wordId, mode, nextReview);
  }

  private UUID selectRandom(
      UUID ownerId, LanguagePairService.AccessScope scope, int eligible, Instant now) {
    RandomCycleRepository.CycleRow cycle =
        cycles.find(ownerId).orElseGet(() -> cycles.start(ownerId, now));
    selection.insertEligibleCycleWords(
        ownerId,
        cycle.cycleId(),
        scope.premium(),
        scope.selectionRequired(),
        scope.sourceLanguage(),
        scope.targetLanguage());
    boolean rollover = false;
    if (selection.unselectedEligible(
            cycle.cycleId(),
            ownerId,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage())
        == 0) {
      UUID previous = cycle.previousWordId();
      cycle = cycles.start(ownerId, now);
      selection.insertEligibleCycleWords(
          ownerId,
          cycle.cycleId(),
          scope.premium(),
          scope.selectionRequired(),
          scope.sourceLanguage(),
          scope.targetLanguage());
      cycles.rememberPrevious(ownerId, previous);
      cycle = cycles.find(ownerId).orElseThrow();
      rollover = true;
      metrics.cycleCompleted();
    }
    boolean avoid = eligible >= 2 && cycle.previousWordId() != null && rollover;
    UUID wordId =
        selection
            .pickRandom(
                cycle.cycleId(),
                ownerId,
                cycle.previousWordId(),
                avoid,
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage())
            .orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT));
    cycles.markSelected(cycle.cycleId(), wordId, now);
    cycles.rememberPrevious(ownerId, wordId);
    return wordId;
  }

  private FlashcardResponse deliver(
      AccountPrincipal account,
      MembershipSnapshot membership,
      UUID interactionId,
      UUID wordId,
      LearningMode mode,
      Instant nextReviewAt) {
    WordEntity word =
        words
            .findByIdAndOwnerId(wordId, account.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    if (word.recycled() || !languagePairs.accessible(account.id(), membership, word)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    VocabularyWordResponse card = queries.toResponses(List.of(word)).getFirst();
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
        nextReviewAt);
  }

  private FlashcardResponse empty(String reason, LearningMode mode) {
    return new FlashcardResponse(
        "EMPTY", reason, null, null, mode.name(), null, null, null, null, null, null);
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
