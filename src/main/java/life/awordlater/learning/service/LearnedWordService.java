package life.awordlater.learning.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.learning.dto.request.LearnedStateRequest;
import life.awordlater.learning.metrics.LearningMetrics;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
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
public class LearnedWordService {

  private final AccountLockService accountLocks;
  private final EntitlementService entitlements;
  private final LanguagePairService languagePairs;
  private final WordRepository words;
  private final VocabularyQueryService queries;
  private final LearningMetrics metrics;
  private final Clock clock;

  public LearnedWordService(
      AccountLockService accountLocks,
      EntitlementService entitlements,
      LanguagePairService languagePairs,
      WordRepository words,
      VocabularyQueryService queries,
      LearningMetrics metrics,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.entitlements = entitlements;
    this.languagePairs = languagePairs;
    this.words = words;
    this.queries = queries;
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
        word.recordContentChange();
        metrics.learnedMarked();
      }
    } else if (word.learned()) {
      word.reactivate();
      word.recordContentChange();
      metrics.learnedReactivated();
    }
    words.saveAndFlush(word);
    return queries.toResponses(List.of(word)).getFirst();
  }
}
