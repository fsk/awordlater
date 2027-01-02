package life.awordlater.learning.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.learning.repository.LearningAccountRepository;
import life.awordlater.learning.repository.LearningObjectiveSourceRepository;
import life.awordlater.learning.repository.LearningProgressRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.LanguagePairService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ObjectiveOutcomeService {

  private final AccountLockService accountLocks;
  private final WordRepository words;
  private final LearningProgressRepository progress;
  private final LearningAccountRepository accounts;
  private final EntitlementService entitlements;
  private final LanguagePairService languagePairs;
  private final LearningObjectiveSourceRepository sources;
  private final Clock clock;

  public ObjectiveOutcomeService(
      AccountLockService accountLocks,
      WordRepository words,
      LearningProgressRepository progress,
      LearningAccountRepository accounts,
      EntitlementService entitlements,
      LanguagePairService languagePairs,
      LearningObjectiveSourceRepository sources,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.words = words;
    this.progress = progress;
    this.accounts = accounts;
    this.entitlements = entitlements;
    this.languagePairs = languagePairs;
    this.sources = sources;
    this.clock = clock;
  }

  @Transactional
  public boolean recordCorrect(UUID ownerId, UUID wordId, String sourceType, UUID sourceId) {
    if (sourceType == null || sourceType.isBlank() || sourceId == null) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    accountLocks.lockRequired(ownerId);
    Instant now = clock.instant();
    ZoneId zone = accounts.zone(ownerId);
    MembershipSnapshot membership = entitlements.resolve(ownerId, now);
    WordEntity word =
        words
            .findByIdAndOwnerId(wordId, ownerId)
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    if (word.recycled() || !languagePairs.accessible(ownerId, membership, word)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    if (!sources.insert(ownerId, sourceType, sourceId, wordId, now)) {
      return false;
    }
    LocalDate day = LocalDate.ofInstant(now, zone);
    boolean inserted = progress.recordObjectiveDay(ownerId, wordId, day, now);
    if (inserted) {
      progress.insertHistory(
          UUID.randomUUID(),
          ownerId,
          wordId,
          null,
          "OBJECTIVE",
          "OBJECTIVE_CORRECT",
          "OBJECTIVE",
          now,
          day,
          word.getContentRevision(),
          null,
          null,
          null);
    }
    return inserted;
  }
}
