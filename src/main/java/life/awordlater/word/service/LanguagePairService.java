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
import life.awordlater.word.dto.request.LanguagePairRetainRequest;
import life.awordlater.word.dto.response.LanguagePairStatusResponse;
import life.awordlater.word.entity.AccountLanguagePairEntity;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.model.LanguageTagPolicy;
import life.awordlater.word.repository.AccountLanguagePairRepository;
import life.awordlater.word.repository.WordRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LanguagePairService {

  private final AccountLanguagePairRepository languagePairs;
  private final WordRepository words;
  private final AccountLockService accountLocks;
  private final EntitlementService entitlements;
  private final Clock clock;

  @Transactional
  public LanguagePairStatusResponse status(AccountPrincipal account) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    observe(account.id(), membership, now);
    AccessScope scope = accessScope(account.id(), membership);
    boolean selectionRequired =
        !scope.premium()
            && scope.sourceLanguage() == null
            && words.findClassifiedPairs(account.id()).size() > 1;
    return new LanguagePairStatusResponse(
        scope.sourceLanguage(), scope.targetLanguage(), selectionRequired);
  }

  @Transactional
  public void retainPair(AccountPrincipal account, LanguagePairRetainRequest request) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    observe(account.id(), membership, now);
    if (membership.limits().languagePairs().isUnlimited()) {
      throw new BusinessException(ErrorCode.CONFLICT);
    }
    String source = LanguageTagPolicy.canonicalize(request.sourceLanguage());
    String target = LanguageTagPolicy.canonicalize(request.targetLanguage());
    boolean owned =
        words.findClassifiedPairs(account.id()).stream()
            .anyMatch(pair -> pair.equals(source + "->" + target));
    if (!owned) {
      throw new BusinessException(ErrorCode.LANGUAGE_PAIR_REJECTED);
    }
    AccountLanguagePairEntity stored =
        languagePairs
            .findById(account.id())
            .orElseGet(() -> AccountLanguagePairEntity.pending(account.id(), now));
    if (stored.isSelectionRequired()) {
      stored.retain(source, target, now);
      languagePairs.save(stored);
      return;
    }
    if (stored.isSelectionLocked()) {
      if (stored.matches(source, target)) {
        return;
      }
      if (stored.getLockedAt() != null
          && entitlements.premiumAccessAfter(account.id(), stored.getLockedAt())) {
        stored.retain(source, target, now);
        languagePairs.save(stored);
        return;
      }
      throw new BusinessException(ErrorCode.LANGUAGE_PAIR_REJECTED);
    }
    stored.retain(source, target, now);
    languagePairs.save(stored);
  }

  void observe(UUID ownerId, MembershipSnapshot membership, Instant now) {
    if (membership.limits().languagePairs().isUnlimited()) {
      languagePairs.findById(ownerId).ifPresent(pair -> pair.unlockForPremium(now));
      return;
    }
    refreshDowngradeState(ownerId, now);
  }

  void requirePairAllowed(
      UUID ownerId, MembershipSnapshot membership, String source, String target, Instant now) {
    observe(ownerId, membership, now);
    if (membership.limits().languagePairs().isUnlimited()) {
      return;
    }
    AccountLanguagePairEntity stored = languagePairs.findById(ownerId).orElse(null);
    if (stored != null && stored.isSelectionRequired()) {
      throw new BusinessException(ErrorCode.LANGUAGE_SELECTION_REQUIRED);
    }
    if (stored != null && stored.getSourceLanguage() != null && !stored.matches(source, target)) {
      throw new BusinessException(ErrorCode.LANGUAGE_PAIR_REJECTED);
    }
  }

  void selectFreePairIfNeeded(
      UUID ownerId, MembershipSnapshot membership, String source, String target, Instant now) {
    if (!membership.limits().languagePairs().isUnlimited()
        && languagePairs.findById(ownerId).isEmpty()) {
      languagePairs.save(AccountLanguagePairEntity.selected(ownerId, source, target, now));
    }
  }

  public AccessScope accessScope(UUID ownerId, MembershipSnapshot membership) {
    if (membership.limits().languagePairs().isUnlimited()) {
      return new AccessScope(true, null, null, false);
    }
    AccountLanguagePairEntity stored = languagePairs.findById(ownerId).orElse(null);
    if (stored != null && stored.isSelectionRequired()) {
      return new AccessScope(false, null, null, true);
    }
    List<String> pairs = words.findClassifiedPairs(ownerId);
    if (pairs.size() > 1) {
      if (stored != null
          && stored.isSelectionLocked()
          && !stored.isSelectionRequired()
          && stored.getSourceLanguage() != null
          && stored.getLockedAt() != null
          && !entitlements.premiumAccessAfter(ownerId, stored.getLockedAt())) {
        return new AccessScope(
            false, stored.getSourceLanguage(), stored.getTargetLanguage(), false);
      }
      return new AccessScope(false, null, null, true);
    }
    if (stored != null && stored.getSourceLanguage() != null) {
      return new AccessScope(false, stored.getSourceLanguage(), stored.getTargetLanguage(), false);
    }
    if (pairs.size() == 1) {
      String[] parts = pairs.getFirst().split("->", 2);
      return new AccessScope(false, parts[0], parts[1], false);
    }
    return new AccessScope(false, null, null, false);
  }

  public boolean accessible(UUID ownerId, MembershipSnapshot membership, WordEntity word) {
    return accessiblePair(ownerId, membership, word.getSourceLanguage(), word.getTargetLanguage());
  }

  boolean accessiblePair(
      UUID ownerId, MembershipSnapshot membership, String source, String target) {
    AccessScope scope = accessScope(ownerId, membership);
    if (scope.premium()) {
      return true;
    }
    if (scope.selectionRequired() || scope.sourceLanguage() == null) {
      return words.findClassifiedPairs(ownerId).size() <= 1 && !scope.selectionRequired();
    }
    return scope.sourceLanguage().equals(source) && scope.targetLanguage().equals(target);
  }

  private void refreshDowngradeState(UUID ownerId, Instant now) {
    List<String> pairs = words.findClassifiedPairs(ownerId);
    AccountLanguagePairEntity stored = languagePairs.findById(ownerId).orElse(null);
    if (pairs.size() > 1
        && (stored == null || !stored.isSelectionLocked() || stored.isSelectionRequired())) {
      AccountLanguagePairEntity created =
          stored == null ? AccountLanguagePairEntity.pending(ownerId, now) : stored;
      created.requireSelection(now);
      languagePairs.save(created);
    } else if (pairs.size() > 1
        && stored != null
        && stored.isSelectionLocked()
        && stored.getLockedAt() != null
        && entitlements.premiumAccessAfter(ownerId, stored.getLockedAt())) {
      stored.requireSelection(now);
      languagePairs.save(stored);
    } else if (pairs.size() == 1 && stored == null) {
      String[] parts = pairs.getFirst().split("->", 2);
      languagePairs.save(AccountLanguagePairEntity.selected(ownerId, parts[0], parts[1], now));
    }
  }

  public record AccessScope(
      boolean premium, String sourceLanguage, String targetLanguage, boolean selectionRequired) {}
}
