package life.awordlater.learning.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.learning.repository.LearningProgressRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ObjectiveOutcomeService {

  private final AccountLockService accountLocks;
  private final WordRepository words;
  private final LearningProgressRepository progress;
  private final Clock clock;

  public ObjectiveOutcomeService(
      AccountLockService accountLocks,
      WordRepository words,
      LearningProgressRepository progress,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.words = words;
    this.progress = progress;
    this.clock = clock;
  }

  @Transactional
  public boolean recordCorrect(UUID ownerId, UUID wordId, java.time.ZoneId zone) {
    accountLocks.lockRequired(ownerId);
    Instant now = clock.instant();
    WordEntity word =
        words
            .findByIdAndOwnerId(wordId, ownerId)
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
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
          word.getContentRevision());
    }
    return inserted;
  }
}
