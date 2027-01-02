package life.awordlater.learning.service;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.learning.model.LearningMode;
import life.awordlater.learning.repository.LearningSelectionRepository;
import life.awordlater.learning.repository.StudyRoundRepository;
import life.awordlater.word.repository.WordEligibilityRepository;
import life.awordlater.word.service.LanguagePairService;
import org.springframework.stereotype.Service;

@Service
public class StudyRoundService {

  private final StudyRoundRepository rounds;
  private final LearningSelectionRepository selection;
  private final WordEligibilityRepository eligibility;

  public StudyRoundService(
      StudyRoundRepository rounds,
      LearningSelectionRepository selection,
      WordEligibilityRepository eligibility) {
    this.rounds = rounds;
    this.selection = selection;
    this.eligibility = eligibility;
  }

  public StudyRoundRepository.RoundRow sync(
      UUID ownerId,
      LearningMode mode,
      LanguagePairService.AccessScope scope,
      boolean includeRetention,
      Instant now) {
    StudyRoundRepository.RoundRow round =
        rounds.find(ownerId, mode.name()).orElseGet(() -> rounds.start(ownerId, mode.name(), now));
    boolean refill =
        rounds.scopeChanged(
            round,
            scope.premium(),
            scope.selectionRequired(),
            scope.sourceLanguage(),
            scope.targetLanguage());
    long current = eligibility.current(ownerId);
    selection.insertEligibleRoundWords(
        ownerId,
        round.roundId(),
        round.syncedEligibilityRevision(),
        refill,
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
        scope.targetLanguage(),
        current);
    return rounds.find(ownerId, mode.name()).orElseThrow();
  }

  public StudyRoundRepository.RoundRow rollover(
      UUID ownerId,
      LearningMode mode,
      LanguagePairService.AccessScope scope,
      boolean includeRetention,
      Instant now,
      UUID previousWordId) {
    StudyRoundRepository.RoundRow round = rounds.start(ownerId, mode.name(), now);
    selection.insertEligibleRoundWords(
        ownerId,
        round.roundId(),
        0,
        true,
        includeRetention,
        scope.premium(),
        scope.selectionRequired(),
        scope.sourceLanguage(),
        scope.targetLanguage());
    if (previousWordId != null) {
      rounds.rememberPrevious(ownerId, mode.name(), previousWordId);
    }
    rounds.markSynced(
        ownerId,
        mode.name(),
        now,
        scope.premium(),
        scope.selectionRequired(),
        scope.sourceLanguage(),
        scope.targetLanguage(),
        eligibility.current(ownerId));
    return rounds.find(ownerId, mode.name()).orElseThrow();
  }

  public void markSelected(UUID roundId, UUID wordId, Instant now) {
    rounds.markSelected(roundId, wordId, now);
  }

  public void rememberPrevious(UUID ownerId, LearningMode mode, UUID wordId) {
    rounds.rememberPrevious(ownerId, mode.name(), wordId);
  }
}
