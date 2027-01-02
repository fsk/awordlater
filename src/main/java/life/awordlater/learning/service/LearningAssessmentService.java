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
import life.awordlater.learning.model.CardPurpose;
import life.awordlater.learning.policy.AdaptiveLearningProfilePolicy;
import life.awordlater.learning.policy.LearnedSuggestionPolicy;
import life.awordlater.learning.policy.LearningLifecyclePolicy;
import life.awordlater.learning.policy.ReactivationPolicy;
import life.awordlater.learning.policy.RetentionPolicy;
import life.awordlater.learning.policy.SpacedRepetitionPolicy;
import life.awordlater.learning.repository.LearningInteractionRepository;
import life.awordlater.learning.repository.LearningProgressRepository;
import life.awordlater.learning.repository.LearningRetentionRepository;
import life.awordlater.learning.repository.StudyRoundRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.Feature;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordEligibilityRepository;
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
  private final LearningRetentionRepository retention;
  private final StudyRoundRepository rounds;
  private final WordRepository words;
  private final WordEligibilityRepository eligibility;
  private final LearningMetrics metrics;
  private final Clock clock;

  public LearningAssessmentService(
      AccountLockService accountLocks,
      EntitlementService entitlements,
      LanguagePairService languagePairs,
      LearningInteractionRepository interactions,
      LearningProgressRepository progress,
      LearningRetentionRepository retention,
      StudyRoundRepository rounds,
      WordRepository words,
      WordEligibilityRepository eligibility,
      LearningMetrics metrics,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.entitlements = entitlements;
    this.languagePairs = languagePairs;
    this.interactions = interactions;
    this.progress = progress;
    this.retention = retention;
    this.rounds = rounds;
    this.words = words;
    this.eligibility = eligibility;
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
            .findLockedByIdAndOwnerId(interaction.wordId(), account.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    if (word.recycled() || !languagePairs.accessible(account.id(), membership, word)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    if (interaction.assessment() != null) {
      if (!interaction.assessment().equals(result.name())) {
        throw new BusinessException(ErrorCode.LEARNING_ASSESSMENT_CONFLICT);
      }
      metrics.assessmentReplayed();
      return replaySnapshot(membership, interaction, result);
    }
    if (LearningLifecyclePolicy.unverifiedDelivery(interaction.deliveryVerified())
        || LearningLifecyclePolicy.contentChanged(
            interaction.contentRevision(), word.getContentRevision())) {
      metrics.staleRejected();
      throw new BusinessException(ErrorCode.LEARNING_CONTENT_CHANGED);
    }
    if (LearningLifecyclePolicy.learningStateChanged(
            interaction.learningRevision(), word.getLearningRevision())
        || interactions.laterAssessmentExists(
            account.id(), word.getId(), interaction.deliveredAt(), interaction.id())) {
      metrics.staleRejected();
      throw new BusinessException(ErrorCode.LEARNING_INTERACTION_STALE);
    }
    if (CardPurpose.RETENTION.name().equals(interaction.purpose())
        && !membership.hasFeature(Feature.SPACED_REPETITION)) {
      throw new BusinessException(ErrorCode.LEARNING_PREMIUM_REQUIRED);
    }
    if (!interactions.assess(interaction.id(), result.name(), now)) {
      throw new BusinessException(ErrorCode.LEARNING_ASSESSMENT_CONFLICT);
    }
    AssessmentResponse response;
    if (CardPurpose.RETENTION.name().equals(interaction.purpose())) {
      response = assessRetention(account, membership, word, interaction, result, now);
    } else {
      response = assessStandard(account, membership, word, interaction, result, now);
    }
    if ("SPACED_REPETITION".equals(interaction.mode())) {
      rounds.releaseAssessed(account.id(), "SPACED_REPETITION", word.getId());
    }
    return response;
  }

  private AssessmentResponse assessStandard(
      AccountPrincipal account,
      MembershipSnapshot membership,
      WordEntity word,
      LearningInteractionRepository.InteractionRow interaction,
      AssessmentResult result,
      Instant now) {
    var current = progress.find(word.getId());
    int remembered = current.map(LearningProgressRepository.ProgressRow::rememberedCount).orElse(0);
    int forgotten =
        current.map(LearningProgressRepository.ProgressRow::notRememberedCount).orElse(0);
    int level = current.map(LearningProgressRepository.ProgressRow::recallLevel).orElse(0);
    Instant next = current.map(LearningProgressRepository.ProgressRow::nextReviewAt).orElse(null);
    String scheduled =
        current.map(LearningProgressRepository.ProgressRow::scheduledKind).orElse(null);
    boolean reactivation =
        current.map(LearningProgressRepository.ProgressRow::reactivationPending).orElse(false);
    if (result == AssessmentResult.REMEMBERED) {
      remembered++;
      metrics.remembered();
    } else {
      forgotten++;
      metrics.notRemembered();
    }
    var schedule =
        reactivation
            ? ReactivationPolicy.apply(level, result, now, account.zone())
            : SpacedRepetitionPolicy.apply(level, next, scheduled, result, now, account.zone());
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
        schedule.scheduledKind(),
        false,
        now);
    word.bumpLearningRevision();
    words.saveAndFlush(word);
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
        word.getContentRevision(),
        SpacedRepetitionPolicy.ALGORITHM_VERSION,
        AdaptiveLearningProfilePolicy.SELECTION_VERSION,
        null);
    return storeAndReturn(
        membership,
        word,
        interaction.id(),
        result,
        remembered,
        forgotten,
        word.learned(),
        schedule.nextReviewAt(),
        CardPurpose.STANDARD);
  }

  private AssessmentResponse assessRetention(
      AccountPrincipal account,
      MembershipSnapshot membership,
      WordEntity word,
      LearningInteractionRepository.InteractionRow interaction,
      AssessmentResult result,
      Instant now) {
    var row =
        retention
            .find(word.getId())
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    if (!word.learned() || !row.active() || !RetentionPolicy.due(row.nextRetentionAt(), now)) {
      throw new BusinessException(ErrorCode.LEARNING_INTERACTION_STALE);
    }
    var current = progress.find(word.getId());
    int remembered = current.map(LearningProgressRepository.ProgressRow::rememberedCount).orElse(0);
    int forgotten =
        current.map(LearningProgressRepository.ProgressRow::notRememberedCount).orElse(0);
    if (result == AssessmentResult.REMEMBERED) {
      remembered++;
      metrics.remembered();
      metrics.retentionSuccess();
      var schedule = RetentionPolicy.succeed(row.stage(), now, account.zone());
      retention.upsert(
          word.getId(),
          account.id(),
          schedule.stage(),
          schedule.nextRetentionAt(),
          schedule.lastRetentionAt(),
          RetentionPolicy.ALGORITHM_VERSION,
          true,
          now);
    } else {
      forgotten++;
      metrics.notRemembered();
      metrics.retentionFailure();
      var failure = RetentionPolicy.fail(now);
      word.reactivate(now);
      word.touchEligibility(now, eligibility.bump(account.id()));
      words.saveAndFlush(word);
      retention.deactivate(word.getId(), now);
      progress.upsert(
          word.getId(),
          account.id(),
          failure.recallLevel(),
          remembered,
          forgotten,
          now,
          result.name(),
          failure.nextReviewAt(),
          SpacedRepetitionPolicy.ALGORITHM_VERSION,
          SpacedRepetitionPolicy.FAILED_RETRY,
          false,
          now);
    }
    if (result == AssessmentResult.REMEMBERED) {
      progress.upsert(
          word.getId(),
          account.id(),
          current.map(LearningProgressRepository.ProgressRow::recallLevel).orElse(0),
          remembered,
          forgotten,
          now,
          result.name(),
          current.map(LearningProgressRepository.ProgressRow::nextReviewAt).orElse(null),
          current
              .map(LearningProgressRepository.ProgressRow::algorithmVersion)
              .orElse(SpacedRepetitionPolicy.ALGORITHM_VERSION),
          current.map(LearningProgressRepository.ProgressRow::scheduledKind).orElse(null),
          current.map(LearningProgressRepository.ProgressRow::reactivationPending).orElse(false),
          now);
      word.bumpLearningRevision();
      words.saveAndFlush(word);
    }
    if (result == AssessmentResult.NOT_REMEMBERED) {
      word.bumpLearningRevision();
      words.saveAndFlush(word);
    }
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
        word.getContentRevision(),
        SpacedRepetitionPolicy.ALGORITHM_VERSION,
        AdaptiveLearningProfilePolicy.SELECTION_VERSION,
        RetentionPolicy.ALGORITHM_VERSION);
    Instant next =
        result == AssessmentResult.NOT_REMEMBERED
            ? RetentionPolicy.fail(now).nextReviewAt()
            : retention
                .find(word.getId())
                .map(LearningRetentionRepository.RetentionRow::nextRetentionAt)
                .orElse(null);
    return storeAndReturn(
        membership,
        word,
        interaction.id(),
        result,
        remembered,
        forgotten,
        word.learned(),
        next,
        CardPurpose.RETENTION);
  }

  private AssessmentResponse storeAndReturn(
      MembershipSnapshot membership,
      WordEntity word,
      UUID interactionId,
      AssessmentResult result,
      int remembered,
      int forgotten,
      boolean learned,
      Instant nextReviewAt,
      CardPurpose purpose) {
    int days = progress.objectiveDays(word.getOwnerId(), word.getId());
    boolean suggested = LearnedSuggestionPolicy.suggested(days, learned);
    Instant exposed = membership.hasFeature(Feature.SPACED_REPETITION) ? nextReviewAt : null;
    interactions.storeSnapshot(
        interactionId,
        remembered,
        forgotten,
        learned,
        suggested,
        exposed,
        purpose.name(),
        SpacedRepetitionPolicy.ALGORITHM_VERSION,
        AdaptiveLearningProfilePolicy.SELECTION_VERSION);
    return new AssessmentResponse(
        interactionId,
        word.getId(),
        result.name(),
        remembered,
        forgotten,
        learned,
        suggested,
        exposed,
        purpose.name());
  }

  private AssessmentResponse replaySnapshot(
      MembershipSnapshot membership,
      LearningInteractionRepository.InteractionRow interaction,
      AssessmentResult result) {
    if (interaction.snapshotRememberedCount() == null) {
      throw new BusinessException(ErrorCode.LEARNING_ASSESSMENT_CONFLICT);
    }
    Instant next =
        membership.hasFeature(Feature.SPACED_REPETITION)
            ? interaction.snapshotNextReviewAt()
            : null;
    return new AssessmentResponse(
        interaction.id(),
        interaction.wordId(),
        result.name(),
        interaction.snapshotRememberedCount(),
        interaction.snapshotNotRememberedCount(),
        Boolean.TRUE.equals(interaction.snapshotLearned()),
        Boolean.TRUE.equals(interaction.snapshotLearnedSuggested()),
        next,
        interaction.snapshotPurpose() == null
            ? CardPurpose.STANDARD.name()
            : interaction.snapshotPurpose());
  }

  private static AssessmentResult parse(String result) {
    try {
      return AssessmentResult.valueOf(result);
    } catch (RuntimeException exception) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
  }
}
