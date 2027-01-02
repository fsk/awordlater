package life.awordlater.word.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.MembershipEvaluation;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.dto.request.VocabularyWordRequest;
import life.awordlater.word.dto.request.VocabularyWordUpdateRequest;
import life.awordlater.word.dto.response.DuplicateWordResponse;
import life.awordlater.word.dto.response.VocabularyWordResponse;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.model.LanguageTagPolicy;
import life.awordlater.word.model.WordNormalizationPolicy;
import life.awordlater.word.policy.RecycleRetentionPolicy;
import life.awordlater.word.repository.WordEligibilityRepository;
import life.awordlater.word.repository.WordRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class VocabularyService {

  private final WordRepository words;
  private final AccountLockService accountLocks;
  private final EntitlementService entitlements;
  private final UsageService usage;
  private final LanguagePairService languagePairs;
  private final VocabularyQueryService queries;
  private final VocabularyContentService content;
  private final RecycleBinService recycleBin;
  private final WordEligibilityRepository eligibility;
  private final Clock clock;

  @Transactional
  public VocabularyWordResponse add(AccountPrincipal account, VocabularyWordRequest request) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipEvaluation evaluation = entitlements.evaluate(account.id(), now);
    MembershipSnapshot membership = evaluation.membership();
    String source = LanguageTagPolicy.canonicalize(request.sourceLanguage());
    String target = LanguageTagPolicy.canonicalize(request.targetLanguage());
    languagePairs.requirePairAllowed(account.id(), membership, source, target, now);
    String display = WordNormalizationPolicy.display(request.word());
    String normalized = WordNormalizationPolicy.normalize(display, source);
    rejectOrPurgeDuplicate(account.id(), normalized, source, target, now);
    WordEntity entity = WordEntity.create(account.id(), display, normalized, source, target);
    entity.touchEligibility(now, eligibility.bump(account.id()));
    entity = words.saveAndFlush(entity);
    entity.replaceClassification(
        content.normalizedEntryType(request.entryType()), request.sourceDictionaryVersionId());
    words.saveAndFlush(entity);
    content.createSenses(entity.getId(), request.meanings());
    usage.chargeWordAddition(account, evaluation);
    languagePairs.selectFreePairIfNeeded(account.id(), membership, source, target, now);
    return queries.toResponses(List.of(entity)).getFirst();
  }

  @Transactional
  public VocabularyWordResponse edit(
      AccountPrincipal account, UUID wordId, VocabularyWordUpdateRequest request) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    WordEntity entity = queries.requireOwned(account.id(), wordId);
    if (entity.recycled() || !languagePairs.accessible(account.id(), membership, entity)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    String source = LanguageTagPolicy.canonicalize(request.sourceLanguage());
    String target = LanguageTagPolicy.canonicalize(request.targetLanguage());
    languagePairs.requirePairAllowed(account.id(), membership, source, target, now);
    String display = WordNormalizationPolicy.display(request.word());
    String normalized = WordNormalizationPolicy.normalize(display, source);
    words
        .findByOwnerIdAndNormalizedWordAndSourceLanguageAndTargetLanguage(
            account.id(), normalized, source, target)
        .filter(existing -> !existing.getId().equals(wordId))
        .ifPresent(
            existing -> {
              if (existing.recycled()
                  && RecycleRetentionPolicy.expired(existing.getDeletedAt(), now)) {
                recycleBin.purgeExpiredIdentity(existing, now);
                return;
              }
              throwDuplicate(existing);
            });
    boolean eligibilityChanged =
        !entity.getSourceLanguage().equals(source) || !entity.getTargetLanguage().equals(target);
    String before = content.educationalFingerprint(entity);
    entity.replaceIdentity(display, normalized, source, target);
    if (eligibilityChanged) {
      entity.touchEligibility(now, eligibility.bump(account.id()));
    }
    entity.replaceClassification(content.normalizedEntryType(request.entryType()), null);
    words.saveAndFlush(entity);
    content.updateSenses(entity.getId(), request.meanings());
    if (!before.equals(content.educationalFingerprint(entity))) {
      entity.recordContentChange();
    }
    words.saveAndFlush(entity);
    return queries.toResponses(List.of(entity)).getFirst();
  }

  private void rejectOrPurgeDuplicate(
      UUID ownerId, String normalized, String source, String target, Instant now) {
    words
        .findLockedByIdentity(ownerId, normalized, source, target)
        .ifPresent(
            existing -> {
              if (existing.recycled()
                  && RecycleRetentionPolicy.expired(existing.getDeletedAt(), now)) {
                recycleBin.purgeExpiredIdentity(existing, now);
                return;
              }
              throwDuplicate(existing);
            });
  }

  private void throwDuplicate(WordEntity existing) {
    throw new DuplicateWordException(
        new DuplicateWordResponse(
            existing.recycled() ? "WORD_IN_RECYCLE_BIN" : "WORD_ALREADY_EXISTS",
            existing.getId(),
            existing.recycled()));
  }
}
