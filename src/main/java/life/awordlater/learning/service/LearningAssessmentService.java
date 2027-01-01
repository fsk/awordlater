package life.awordlater.learning.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.learning.dto.request.AssessmentRequest;
import life.awordlater.learning.dto.response.AssessmentResponse;
import life.awordlater.learning.metrics.LearningMetrics;
import life.awordlater.learning.model.AssessmentResult;
import life.awordlater.learning.policy.LearnedSuggestionPolicy;
import life.awordlater.learning.policy.SpacedRepetitionPolicy;
import life.awordlater.learning.repository.LearningInteractionRepository;
import life.awordlater.learning.repository.LearningProgressRepository;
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
public class LearningAssessmentService {

  private final AccountLockService accountLocks;
  private final EntitlementService entitlements;
  private final LanguagePairService languagePairs;
  private final LearningInteractionRepository interactions;
  private final LearningProgressRepository progress;
  private final WordRepository words;
  private final LearningMetrics metrics;
  private final Clock clock;

  public LearningAssessmentService(
      AccountLockService accountLocks,
      EntitlementService entitlements,
      LanguagePairService languagePairs,
      LearningInteractionRepository interactions,
      LearningProgressRepository progress,
      WordRepository words,
      LearningMetrics metrics,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.entitlements = entitlements;
    this.languagePairs = languagePairs;
    this.interactions = interactions;
    this.progress = progress;
    this.words = words;
    this.metrics = metrics;
    this.clock = clock;
  }

  @Transactional
  public AssessmentResponse assess(
      AccountPrincipal account, UUID interactionId, AssessmentRequest request) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    AssessmentResult result = parse(request.result());
    var interaction =
        interactions
            .findOwned(account.id(), interactionId)
            .orElseThrow(() -> new BusinessException(ErrorCode.LEARNING_INTERACTION_NOT_FOUND));
    WordEntity word =
        words
            .findByIdAndOwnerId(interaction.wordId(), account.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    if (word.recycled() || !languagePairs.accessible(account.id(), membership, word)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    if (interaction.assessment() != null) {
      if (!interaction.assessment().equals(result.name())) {
        throw new BusinessException(ErrorCode.LEARNING_ASSESSMENT_CONFLICT);
      }
      metrics.assessmentReplayed();
      return snapshot(account, membership, word, interaction.id(), result);
    }
    if (!interactions.assess(interaction.id(), result.name(), now)) {
      throw new BusinessException(ErrorCode.LEARNING_ASSESSMENT_CONFLICT);
    }
    var current = progress.find(word.getId());
    int remembered = current.map(LearningProgressRepository.ProgressRow::rememberedCount).orElse(0);
    int forgotten =
        current.map(LearningProgressRepository.ProgressRow::notRememberedCount).orElse(0);
    int level = current.map(LearningProgressRepository.ProgressRow::recallLevel).orElse(0);
    Instant next = current.map(LearningProgressRepository.ProgressRow::nextReviewAt).orElse(null);
    if (result == AssessmentResult.REMEMBERED) {
      remembered++;
      metrics.remembered();
    } else {
      forgotten++;
      metrics.notRemembered();
    }
    var schedule = SpacedRepetitionPolicy.apply(level, next, result, now, account.zone());
    progress.upsert(
        word.getId(),
        account.id(),
        schedule.recallLevel(),
        remembered,
        forgotten,
        now,
        result.name(),
        schedule.nextReviewAt(),
        SpacedRepetitionPolicy.ALGORITHM_VERSION,
        now);
    progress.insertHistory(
        UUID.randomUUID(),
        account.id(),
        word.getId(),
        interaction.id(),
        interaction.mode(),
        result.name(),
        "SELF_ASSESSMENT",
        now,
        LocalDate.ofInstant(now, account.zone()),
        word.getContentRevision());
    return snapshot(account, membership, word, interaction.id(), result);
  }

  private AssessmentResponse snapshot(
      AccountPrincipal account,
      MembershipSnapshot membership,
      WordEntity word,
      UUID interactionId,
      AssessmentResult result) {
    var current = progress.findOwned(account.id(), word.getId());
    int days = progress.objectiveDays(account.id(), word.getId());
    return new AssessmentResponse(
        interactionId,
        word.getId(),
        result.name(),
        current.map(LearningProgressRepository.ProgressRow::rememberedCount).orElse(0),
        current.map(LearningProgressRepository.ProgressRow::notRememberedCount).orElse(0),
        word.learned(),
        LearnedSuggestionPolicy.suggested(days, word.learned()),
        membership.hasFeature(Feature.SPACED_REPETITION)
            ? current.map(LearningProgressRepository.ProgressRow::nextReviewAt).orElse(null)
            : null);
  }

  private static AssessmentResult parse(String result) {
    try {
      return AssessmentResult.valueOf(result);
    } catch (RuntimeException exception) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
  }
}
