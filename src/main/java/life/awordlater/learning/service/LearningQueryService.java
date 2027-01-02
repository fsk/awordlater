package life.awordlater.learning.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import life.awordlater.learning.dto.response.LearningHistoryItemResponse;
import life.awordlater.learning.dto.response.LearningHistoryPageResponse;
import life.awordlater.learning.dto.response.LearningProgressResponse;
import life.awordlater.learning.dto.response.WordProgressResponse;
import life.awordlater.learning.policy.LearnedSuggestionPolicy;
import life.awordlater.learning.repository.LearningProgressRepository;
import life.awordlater.learning.repository.LearningSelectionRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.Feature;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.LanguagePairService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class LearningQueryService {

  private final EntitlementService entitlements;
  private final LanguagePairService languagePairs;
  private final LearningSelectionRepository selection;
  private final LearningProgressRepository progress;
  private final WordRepository words;
  private final Clock clock;

  public LearningQueryService(
      EntitlementService entitlements,
      LanguagePairService languagePairs,
      LearningSelectionRepository selection,
      LearningProgressRepository progress,
      WordRepository words,
      Clock clock) {
    this.entitlements = entitlements;
    this.languagePairs = languagePairs;
    this.selection = selection;
    this.progress = progress;
    this.words = words;
    this.clock = clock;
  }

  public LearningProgressResponse progress(AccountPrincipal account) {
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    LanguagePairService.AccessScope scope = languagePairs.accessScope(account.id(), membership);
    int remaining =
        scope.selectionRequired()
            ? 0
            : selection.eligibleCount(
                account.id(),
                scope.premium(),
                scope.selectionRequired(),
                scope.sourceLanguage(),
                scope.targetLanguage());
    int learned = progress.learnedCount(account.id());
    var stats = progress.stats(account.id());
    List<String> modes = new ArrayList<>();
    modes.add("RANDOM");
    Integer due = null;
    if (membership.hasFeature(Feature.SPACED_REPETITION)) {
      modes.add("SPACED_REPETITION");
      due =
          scope.selectionRequired()
              ? 0
              : selection.dueCount(
                  account.id(),
                  now,
                  scope.premium(),
                  scope.selectionRequired(),
                  scope.sourceLanguage(),
                  scope.targetLanguage());
    }
    return new LearningProgressResponse(
        remaining + learned,
        learned,
        remaining,
        stats == null ? 0 : stats.remembered(),
        stats == null ? 0 : stats.notRemembered(),
        due,
        stats == null ? null : stats.lastStudiedAt(),
        modes);
  }

  public WordProgressResponse word(AccountPrincipal account, UUID wordId) {
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    WordEntity word =
        words
            .findByIdAndOwnerId(wordId, account.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    if (word.recycled() || !languagePairs.accessible(account.id(), membership, word)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    var row = progress.findOwned(account.id(), wordId);
    int days = progress.objectiveDays(account.id(), wordId);
    return new WordProgressResponse(
        wordId,
        word.learned(),
        LearnedSuggestionPolicy.suggested(days, word.learned()),
        row.map(LearningProgressRepository.ProgressRow::recallLevel).orElse(0),
        row.map(LearningProgressRepository.ProgressRow::rememberedCount).orElse(0),
        row.map(LearningProgressRepository.ProgressRow::notRememberedCount).orElse(0),
        row.map(LearningProgressRepository.ProgressRow::lastStudiedAt).orElse(null),
        row.map(LearningProgressRepository.ProgressRow::lastOutcome).orElse(null),
        membership.hasFeature(Feature.SPACED_REPETITION)
                && !row.map(LearningProgressRepository.ProgressRow::reactivationPending)
                    .orElse(false)
            ? row.map(LearningProgressRepository.ProgressRow::nextReviewAt).orElse(null)
            : null);
  }

  public LearningHistoryPageResponse history(
      AccountPrincipal account, Integer limit, Integer offset) {
    int boundLimit = limit == null ? 50 : Math.min(100, Math.max(1, limit));
    int boundOffset = offset == null ? 0 : Math.max(0, offset);
    List<LearningHistoryItemResponse> items =
        progress.history(account.id(), boundLimit, boundOffset).stream()
            .map(
                row ->
                    new LearningHistoryItemResponse(
                        row.id(),
                        row.wordId(),
                        row.interactionId(),
                        row.mode(),
                        row.outcome(),
                        row.outcomeSource(),
                        row.occurredAt(),
                        row.localDate()))
            .toList();
    return new LearningHistoryPageResponse(items, boundLimit, boundOffset);
  }
}
