package life.awordlater.learning.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.learning.dto.request.LearnedStateRequest;
import life.awordlater.learning.metrics.LearningMetrics;
import life.awordlater.learning.policy.RetentionPolicy;
import life.awordlater.learning.repository.LearningProgressRepository;
import life.awordlater.learning.repository.LearningRetentionRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.word.dto.response.VocabularyWordResponse;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordEligibilityRepository;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.LanguagePairService;
import life.awordlater.word.service.VocabularyQueryService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LearnedWordService {

  private final AccountLockService accountLocks;
  private final EntitlementService entitlements;
  private final LanguagePairService languagePairs;
  private final WordRepository words;
  private final VocabularyQueryService queries;
  private final LearningRetentionRepository retention;
  private final LearningProgressRepository progress;
  private final WordEligibilityRepository eligibility;
  private final LearningMetrics metrics;
  private final Clock clock;

  public LearnedWordService(
      AccountLockService accountLocks,
      EntitlementService entitlements,
      LanguagePairService languagePairs,
      WordRepository words,
      VocabularyQueryService queries,
      LearningRetentionRepository retention,
      LearningProgressRepository progress,
      WordEligibilityRepository eligibility,
      LearningMetrics metrics,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.entitlements = entitlements;
    this.languagePairs = languagePairs;
    this.words = words;
    this.queries = queries;
    this.retention = retention;
    this.progress = progress;
    this.eligibility = eligibility;
    this.metrics = metrics;
    this.clock = clock;
  }

  @Transactional
  public VocabularyWordResponse update(
      AccountPrincipal account, UUID wordId, LearnedStateRequest request) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    WordEntity word =
        words
            .findLockedByIdAndOwnerId(wordId, account.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    if (word.recycled() || !languagePairs.accessible(account.id(), membership, word)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    if (Boolean.TRUE.equals(request.learned())) {
      if (!word.learned()) {
        word.markLearned(now);
        word.touchEligibility(now, eligibility.bump(account.id()));
        retention.upsert(
            word.getId(),
            account.id(),
            0,
            RetentionPolicy.firstCheckAt(now, account.zone()),
            null,
            RetentionPolicy.ALGORITHM_VERSION,
            true,
            now);
        metrics.learnedMarked();
      }
    } else if (word.learned()) {
      word.reactivate(now);
      word.touchEligibility(now, eligibility.bump(account.id()));
      retention.deactivate(word.getId(), now);
      progress.markReactivation(word.getId(), account.id(), now);
      metrics.learnedReactivated();
    }
    words.saveAndFlush(word);
    return queries.toResponses(List.of(word)).getFirst();
  }
}
