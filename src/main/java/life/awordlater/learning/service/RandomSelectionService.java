package life.awordlater.learning.service;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.learning.model.LearningMode;
import life.awordlater.learning.repository.LearningSelectionRepository;
import life.awordlater.learning.repository.StudyRoundRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.word.service.LanguagePairService;
import org.springframework.stereotype.Service;

@Service
public class RandomSelectionService {

  private final StudyRoundService rounds;
  private final LearningSelectionRepository selection;

  public RandomSelectionService(StudyRoundService rounds, LearningSelectionRepository selection) {
    this.rounds = rounds;
    this.selection = selection;
  }

  public Candidate select(UUID ownerId, LanguagePairService.AccessScope scope, Instant now) {
    StudyRoundRepository.RoundRow round =
        rounds.sync(ownerId, LearningMode.RANDOM, scope, false, now);
    UUID picked = pick(round, ownerId, scope, false);
    if (picked != null) {
      return new Candidate(picked, round.roundId());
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
    round = rounds.rollover(ownerId, LearningMode.RANDOM, scope, false, now, previous);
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
    picked = pick(round, ownerId, scope, remaining >= 2 && previous != null);
    return picked == null ? null : new Candidate(picked, round.roundId());
  }

  private UUID pick(
      StudyRoundRepository.RoundRow round,
      UUID ownerId,
      LanguagePairService.AccessScope scope,
      boolean avoidPrevious) {
    return selection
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
  }

  public record Candidate(UUID wordId, UUID roundId) {}
}
