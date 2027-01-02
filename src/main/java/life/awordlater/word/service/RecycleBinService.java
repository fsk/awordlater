package life.awordlater.word.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.word.dto.response.VocabularyWordResponse;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.policy.RecycleRetentionPolicy;
import life.awordlater.word.repository.WordEligibilityRepository;
import life.awordlater.word.repository.WordRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class RecycleBinService {

  private final WordRepository words;
  private final AccountLockService accountLocks;
  private final EntitlementService entitlements;
  private final LanguagePairService languagePairs;
  private final VocabularyQueryService queries;
  private final VocabularyContentService content;
  private final WordEligibilityRepository eligibility;
  private final Clock clock;

  @Transactional
  public void recycle(AccountPrincipal account, UUID wordId) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    languagePairs.observe(account.id(), membership, now);
    WordEntity entity = requireOwned(account.id(), wordId);
    if (entity.recycled() || !languagePairs.accessible(account.id(), membership, entity)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    entity.recycle(now);
    entity.touchEligibility(now, eligibility.bump(account.id()));
    words.save(entity);
  }

  @Transactional
  public VocabularyWordResponse restore(AccountPrincipal account, UUID wordId) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    languagePairs.observe(account.id(), membership, now);
    WordEntity entity = requireOwnedLocked(account.id(), wordId);
    if (!entity.recycled() || !RecycleRetentionPolicy.restorable(entity.getDeletedAt(), now)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    if (!languagePairs.accessible(account.id(), membership, entity)) {
      throw new BusinessException(ErrorCode.LANGUAGE_PAIR_REJECTED);
    }
    entity.restore(now);
    entity.touchEligibility(now, eligibility.bump(account.id()));
    words.save(entity);
    return queries.toResponses(List.of(entity)).getFirst();
  }

  @Transactional
  public void permanentlyDelete(AccountPrincipal account, UUID wordId) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    languagePairs.observe(account.id(), membership, now);
    WordEntity entity = requireOwnedLocked(account.id(), wordId);
    if (!entity.recycled()) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    if (!languagePairs.accessible(account.id(), membership, entity)) {
      throw new BusinessException(ErrorCode.LANGUAGE_PAIR_REJECTED);
    }
    purge(entity);
  }

  @Transactional
  public int purgeExpired(int batchSize) {
    Instant cutoff = RecycleRetentionPolicy.cutoff(clock.instant());
    List<UUID> ids = words.lockExpiredIds(cutoff, batchSize);
    for (UUID id : ids) {
      words.findById(id).filter(WordEntity::recycled).ifPresent(this::purge);
    }
    return ids.size();
  }

  void purgeExpiredIdentity(WordEntity existing, Instant now) {
    if (existing.recycled() && RecycleRetentionPolicy.expired(existing.getDeletedAt(), now)) {
      purge(existing);
      words.flush();
    }
  }

  private void purge(WordEntity entity) {
    content.deleteChildren(entity.getId());
    words.delete(entity);
  }

  private WordEntity requireOwned(UUID ownerId, UUID wordId) {
    return words
        .findByIdAndOwnerId(wordId, ownerId)
        .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
  }

  private WordEntity requireOwnedLocked(UUID ownerId, UUID wordId) {
    return words
        .findLockedByIdAndOwnerId(wordId, ownerId)
        .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
  }
}
