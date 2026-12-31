package life.awordlater.word.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.dto.request.ExampleRequest;
import life.awordlater.word.dto.request.LanguagePairRetainRequest;
import life.awordlater.word.dto.request.SenseRequest;
import life.awordlater.word.dto.request.VocabularyWordRequest;
import life.awordlater.word.dto.response.DuplicateWordResponse;
import life.awordlater.word.dto.response.ExampleResponse;
import life.awordlater.word.dto.response.LanguagePairStatusResponse;
import life.awordlater.word.dto.response.SenseResponse;
import life.awordlater.word.dto.response.VocabularyPageResponse;
import life.awordlater.word.dto.response.VocabularyWordResponse;
import life.awordlater.word.entity.AccountLanguagePairEntity;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.entity.WordExampleEntity;
import life.awordlater.word.entity.WordLexicalRelationEntity;
import life.awordlater.word.entity.WordSenseEntity;
import life.awordlater.word.mapper.VocabularyMapper;
import life.awordlater.word.model.LanguageSide;
import life.awordlater.word.model.LanguageTagPolicy;
import life.awordlater.word.model.LexicalRelationType;
import life.awordlater.word.model.WordNormalizationPolicy;
import life.awordlater.word.repository.AccountLanguagePairRepository;
import life.awordlater.word.repository.WordExampleRepository;
import life.awordlater.word.repository.WordLexicalRelationRepository;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.repository.WordSenseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class VocabularyService {

  static final int DEFAULT_LIMIT = 50;
  static final int MAX_LIMIT = 100;
  static final long RETENTION_SECONDS = 30L * 24 * 60 * 60;

  private final WordRepository words;
  private final WordSenseRepository senses;
  private final WordLexicalRelationRepository relations;
  private final WordExampleRepository examples;
  private final AccountLanguagePairRepository languagePairs;
  private final AccountLockService accountLocks;
  private final EntitlementService entitlements;
  private final UsageService usage;
  private final VocabularyMapper mapper;
  private final PersistenceExceptionClassifier persistence;
  private final Clock clock;

  public VocabularyPageResponse list(AccountPrincipal account, Integer limit, Integer offset) {
    MembershipSnapshot membership = entitlements.resolve(account.id());
    AccessScope scope = accessScope(account.id(), membership);
    List<WordEntity> page =
        words.findAccessible(
            account.id(),
            scope.premium(),
            scope.sourceLanguage(),
            scope.targetLanguage(),
            PageRequest.of(pageIndex(limit, offset), boundLimit(limit)));
    return new VocabularyPageResponse(toResponses(page), boundLimit(limit), boundOffset(offset));
  }

  public VocabularyWordResponse get(AccountPrincipal account, UUID wordId) {
    WordEntity word = requireOwned(account.id(), wordId);
    MembershipSnapshot membership = entitlements.resolve(account.id());
    if (word.recycled() || !accessible(account.id(), membership, word)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    return toResponses(List.of(word)).getFirst();
  }

  public VocabularyPageResponse recycleBin(
      AccountPrincipal account, Integer limit, Integer offset) {
    List<WordEntity> page =
        words.findByOwnerIdAndDeletedAtIsNotNullOrderByDeletedAtDesc(
            account.id(), PageRequest.of(pageIndex(limit, offset), boundLimit(limit)));
    return new VocabularyPageResponse(toResponses(page), boundLimit(limit), boundOffset(offset));
  }

  public LanguagePairStatusResponse languagePair(AccountPrincipal account) {
    MembershipSnapshot membership = entitlements.resolve(account.id());
    AccessScope scope = accessScope(account.id(), membership);
    boolean selectionRequired =
        !scope.premium()
            && scope.sourceLanguage() == null
            && words.findClassifiedPairs(account.id()).size() > 1;
    return new LanguagePairStatusResponse(
        scope.sourceLanguage(), scope.targetLanguage(), selectionRequired);
  }

  public DuplicateWordResponse lookupDuplicate(
      AccountPrincipal account, VocabularyWordRequest request) {
    String source = LanguageTagPolicy.canonicalize(request.sourceLanguage());
    String target = LanguageTagPolicy.canonicalize(request.targetLanguage());
    String normalized =
        WordNormalizationPolicy.normalize(WordNormalizationPolicy.display(request.word()), source);
    return words
        .findByOwnerIdAndNormalizedWordAndSourceLanguageAndTargetLanguage(
            account.id(), normalized, source, target)
        .map(
            existing ->
                new DuplicateWordResponse(
                    existing.recycled() ? "WORD_IN_RECYCLE_BIN" : "WORD_ALREADY_EXISTS",
                    existing.getId(),
                    existing.recycled()))
        .orElse(null);
  }

  public boolean duplicateConstraint(DataIntegrityViolationException exception) {
    return persistence.duplicateWord(exception);
  }

  @Transactional
  public VocabularyWordResponse add(AccountPrincipal account, VocabularyWordRequest request) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    String source = LanguageTagPolicy.canonicalize(request.sourceLanguage());
    String target = LanguageTagPolicy.canonicalize(request.targetLanguage());
    requirePairAllowed(account.id(), membership, source, target, now);
    String display = WordNormalizationPolicy.display(request.word());
    String normalized = WordNormalizationPolicy.normalize(display, source);
    rejectDuplicate(account.id(), normalized, source, target);
    WordEntity entity =
        words.save(
            WordEntity.builder()
                .ownerId(account.id())
                .word(display)
                .language(null)
                .meanings(senseTexts(request.meanings()))
                .synonyms(null)
                .build());
    entity.classify(display, normalized, source, target);
    words.saveAndFlush(entity);
    replaceSenses(entity.getId(), request.meanings());
    usage.chargeWordAddition(account);
    selectFreePairIfNeeded(account.id(), membership, source, target, now);
    return toResponses(List.of(entity)).getFirst();
  }

  @Transactional
  public VocabularyWordResponse edit(
      AccountPrincipal account, UUID wordId, VocabularyWordRequest request) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    WordEntity entity = requireOwned(account.id(), wordId);
    if (entity.recycled() || !accessible(account.id(), membership, entity)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    String source = LanguageTagPolicy.canonicalize(request.sourceLanguage());
    String target = LanguageTagPolicy.canonicalize(request.targetLanguage());
    requirePairAllowed(account.id(), membership, source, target, now);
    String display = WordNormalizationPolicy.display(request.word());
    String normalized = WordNormalizationPolicy.normalize(display, source);
    words
        .findByOwnerIdAndNormalizedWordAndSourceLanguageAndTargetLanguage(
            account.id(), normalized, source, target)
        .filter(existing -> !existing.getId().equals(wordId))
        .ifPresent(this::throwDuplicate);
    entity.updateContent(display, null, senseTexts(request.meanings()), null);
    entity.classify(display, normalized, source, target);
    words.saveAndFlush(entity);
    replaceSenses(entity.getId(), request.meanings());
    return toResponses(List.of(entity)).getFirst();
  }

  @Transactional
  public void recycle(AccountPrincipal account, UUID wordId) {
    accountLocks.lockRequired(account.id());
    WordEntity entity = requireOwned(account.id(), wordId);
    if (entity.recycled()) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    entity.recycle(clock.instant());
    words.save(entity);
  }

  @Transactional
  public VocabularyWordResponse restore(AccountPrincipal account, UUID wordId) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    WordEntity entity = requireOwnedLocked(account.id(), wordId);
    if (!entity.recycled()) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    if (entity.classified()
        && !accessiblePair(
            account.id(), membership, entity.getSourceLanguage(), entity.getTargetLanguage())) {
      throw new BusinessException(ErrorCode.LANGUAGE_PAIR_REJECTED);
    }
    entity.restore();
    words.save(entity);
    return toResponses(List.of(entity)).getFirst();
  }

  @Transactional
  public void permanentlyDelete(AccountPrincipal account, UUID wordId) {
    accountLocks.lockRequired(account.id());
    WordEntity entity = requireOwnedLocked(account.id(), wordId);
    if (!entity.recycled()) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    deleteChildren(entity.getId());
    words.delete(entity);
  }

  @Transactional
  public void retainPair(AccountPrincipal account, LanguagePairRetainRequest request) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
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
            .orElseGet(() -> AccountLanguagePairEntity.selected(account.id(), source, target, now));
    stored.retain(source, target, now);
    languagePairs.save(stored);
  }

  public List<UUID> eligiblePlanWordIds(UUID ownerId, MembershipSnapshot membership) {
    boolean premium = membership.limits().languagePairs().isUnlimited();
    AccountLanguagePairEntity stored = languagePairs.findById(ownerId).orElse(null);
    boolean selectionRequired = stored != null && stored.isSelectionRequired();
    String source = stored == null ? null : stored.getSourceLanguage();
    String target = stored == null ? null : stored.getTargetLanguage();
    return words.findEligiblePlanIds(ownerId, premium, selectionRequired, source, target);
  }

  @Transactional
  public int purgeExpired(int batchSize) {
    Instant cutoff = clock.instant().minusSeconds(RETENTION_SECONDS);
    List<UUID> ids = words.lockExpiredIds(cutoff, batchSize);
    for (UUID id : ids) {
      words
          .findById(id)
          .filter(WordEntity::recycled)
          .ifPresent(
              word -> {
                deleteChildren(word.getId());
                words.delete(word);
              });
    }
    return ids.size();
  }

  private void requirePairAllowed(
      UUID ownerId, MembershipSnapshot membership, String source, String target, Instant now) {
    if (membership.limits().languagePairs().isUnlimited()) {
      languagePairs.findById(ownerId).ifPresent(pair -> pair.clearRestriction(now));
      return;
    }
    refreshDowngradeState(ownerId, membership, now);
    AccountLanguagePairEntity stored = languagePairs.findById(ownerId).orElse(null);
    if (stored != null && stored.isSelectionRequired()) {
      throw new BusinessException(ErrorCode.LANGUAGE_SELECTION_REQUIRED);
    }
    if (stored != null && stored.getSourceLanguage() != null && !stored.matches(source, target)) {
      throw new BusinessException(ErrorCode.LANGUAGE_PAIR_REJECTED);
    }
  }

  private void selectFreePairIfNeeded(
      UUID ownerId, MembershipSnapshot membership, String source, String target, Instant now) {
    if (!membership.limits().languagePairs().isUnlimited()
        && languagePairs.findById(ownerId).isEmpty()) {
      languagePairs.save(AccountLanguagePairEntity.selected(ownerId, source, target, now));
    }
  }

  private void refreshDowngradeState(UUID ownerId, MembershipSnapshot membership, Instant now) {
    if (membership.limits().languagePairs().isUnlimited()) {
      return;
    }
    List<String> pairs = words.findClassifiedPairs(ownerId);
    AccountLanguagePairEntity stored = languagePairs.findById(ownerId).orElse(null);
    if (pairs.size() > 1 && (stored == null || stored.getSourceLanguage() == null)) {
      AccountLanguagePairEntity created =
          stored == null ? AccountLanguagePairEntity.selected(ownerId, null, null, now) : stored;
      created.requireSelection(now);
      languagePairs.save(created);
    } else if (pairs.size() == 1 && stored == null) {
      String[] parts = pairs.getFirst().split("->", 2);
      languagePairs.save(AccountLanguagePairEntity.selected(ownerId, parts[0], parts[1], now));
    }
  }

  private AccessScope accessScope(UUID ownerId, MembershipSnapshot membership) {
    if (membership.limits().languagePairs().isUnlimited()) {
      return new AccessScope(true, null, null);
    }
    AccountLanguagePairEntity stored = languagePairs.findById(ownerId).orElse(null);
    if (stored != null && stored.isSelectionRequired()) {
      return new AccessScope(false, null, null);
    }
    if (stored != null && stored.getSourceLanguage() != null) {
      return new AccessScope(false, stored.getSourceLanguage(), stored.getTargetLanguage());
    }
    List<String> pairs = words.findClassifiedPairs(ownerId);
    if (pairs.size() == 1) {
      String[] parts = pairs.getFirst().split("->", 2);
      return new AccessScope(false, parts[0], parts[1]);
    }
    return new AccessScope(false, null, null);
  }

  private boolean accessible(UUID ownerId, MembershipSnapshot membership, WordEntity word) {
    if (!word.classified()) {
      return true;
    }
    return accessiblePair(ownerId, membership, word.getSourceLanguage(), word.getTargetLanguage());
  }

  private boolean accessiblePair(
      UUID ownerId, MembershipSnapshot membership, String source, String target) {
    AccessScope scope = accessScope(ownerId, membership);
    if (scope.premium()) {
      return true;
    }
    if (scope.sourceLanguage() == null) {
      return words.findClassifiedPairs(ownerId).size() <= 1;
    }
    return scope.sourceLanguage().equals(source) && scope.targetLanguage().equals(target);
  }

  private void rejectDuplicate(UUID ownerId, String normalized, String source, String target) {
    words
        .findByOwnerIdAndNormalizedWordAndSourceLanguageAndTargetLanguage(
            ownerId, normalized, source, target)
        .ifPresent(this::throwDuplicate);
  }

  private void throwDuplicate(WordEntity existing) {
    throw new DuplicateWordException(
        new DuplicateWordResponse(
            existing.recycled() ? "WORD_IN_RECYCLE_BIN" : "WORD_ALREADY_EXISTS",
            existing.getId(),
            existing.recycled()));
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

  private void replaceSenses(UUID wordId, List<SenseRequest> requests) {
    deleteChildren(wordId);
    int sensePosition = 0;
    for (SenseRequest request : requests) {
      WordSenseEntity sense =
          senses.save(WordSenseEntity.create(wordId, request.meaning().trim(), sensePosition++));
      saveRelations(
          sense.getId(),
          LexicalRelationType.SYNONYM,
          LanguageSide.SOURCE,
          request.sourceSynonyms());
      saveRelations(
          sense.getId(),
          LexicalRelationType.SYNONYM,
          LanguageSide.TARGET,
          request.targetSynonyms());
      saveRelations(
          sense.getId(),
          LexicalRelationType.ANTONYM,
          LanguageSide.SOURCE,
          request.sourceAntonyms());
      saveRelations(
          sense.getId(),
          LexicalRelationType.ANTONYM,
          LanguageSide.TARGET,
          request.targetAntonyms());
      saveExamples(sense.getId(), request.examples());
    }
  }

  private void saveRelations(
      UUID senseId, LexicalRelationType type, LanguageSide side, List<String> values) {
    if (values == null) {
      return;
    }
    int position = 0;
    for (String value : values) {
      relations.save(
          WordLexicalRelationEntity.create(senseId, type, side, value.trim(), position++));
    }
  }

  private void saveExamples(UUID senseId, List<ExampleRequest> values) {
    if (values == null) {
      return;
    }
    int position = 0;
    for (ExampleRequest value : values) {
      examples.save(
          WordExampleEntity.create(
              senseId,
              value.sentence().trim(),
              value.translation() == null || value.translation().isBlank()
                  ? null
                  : value.translation().trim(),
              position++));
    }
  }

  private void deleteChildren(UUID wordId) {
    List<UUID> senseIds =
        senses.findByWordIdOrderByPositionAsc(wordId).stream().map(WordSenseEntity::getId).toList();
    if (!senseIds.isEmpty()) {
      relations.deleteBySenseIdIn(senseIds);
      examples.deleteBySenseIdIn(senseIds);
    }
    senses.deleteByWordId(wordId);
    relations.flush();
    examples.flush();
    senses.flush();
  }

  private List<VocabularyWordResponse> toResponses(List<WordEntity> page) {
    if (page.isEmpty()) {
      return List.of();
    }
    List<UUID> wordIds = page.stream().map(WordEntity::getId).toList();
    List<WordSenseEntity> senseRows = senses.findByWordIdInOrderByWordIdAscPositionAsc(wordIds);
    Map<UUID, List<WordSenseEntity>> sensesByWord = new HashMap<>();
    for (WordSenseEntity sense : senseRows) {
      sensesByWord.computeIfAbsent(sense.getWordId(), ignored -> new ArrayList<>()).add(sense);
    }
    List<UUID> senseIds = senseRows.stream().map(WordSenseEntity::getId).toList();
    List<WordLexicalRelationEntity> relationRows =
        senseIds.isEmpty() ? List.of() : relations.findBySenseIdInOrderByPositionAsc(senseIds);
    List<WordExampleEntity> exampleRows =
        senseIds.isEmpty() ? List.of() : examples.findBySenseIdInOrderByPositionAsc(senseIds);
    List<VocabularyWordResponse> mapped = new ArrayList<>();
    for (WordEntity word : page) {
      mapped.add(
          mapper.toResponse(
              word,
              senseResponses(
                  word,
                  sensesByWord.getOrDefault(word.getId(), List.of()),
                  relationRows,
                  exampleRows)));
    }
    return mapped;
  }

  private List<SenseResponse> senseResponses(
      WordEntity word,
      List<WordSenseEntity> senseRows,
      List<WordLexicalRelationEntity> relationRows,
      List<WordExampleEntity> exampleRows) {
    if (senseRows.isEmpty()) {
      return word.getMeanings().stream()
          .map(
              meaning ->
                  new SenseResponse(
                      word.getId(), meaning, List.of(), List.of(), List.of(), List.of(), List.of()))
          .toList();
    }
    List<SenseResponse> mapped = new ArrayList<>();
    for (WordSenseEntity sense : senseRows) {
      mapped.add(
          new SenseResponse(
              sense.getId(),
              sense.getMeaning(),
              texts(relationRows, sense.getId(), LexicalRelationType.SYNONYM, LanguageSide.SOURCE),
              texts(relationRows, sense.getId(), LexicalRelationType.SYNONYM, LanguageSide.TARGET),
              texts(relationRows, sense.getId(), LexicalRelationType.ANTONYM, LanguageSide.SOURCE),
              texts(relationRows, sense.getId(), LexicalRelationType.ANTONYM, LanguageSide.TARGET),
              exampleRows.stream()
                  .filter(example -> example.getSenseId().equals(sense.getId()))
                  .map(
                      example ->
                          new ExampleResponse(example.getSentence(), example.getTranslation()))
                  .toList()));
    }
    return mapped;
  }

  private static List<String> texts(
      List<WordLexicalRelationEntity> rows,
      UUID senseId,
      LexicalRelationType type,
      LanguageSide side) {
    return rows.stream()
        .filter(
            row ->
                row.getSenseId().equals(senseId)
                    && row.getRelationType() == type
                    && row.getLanguageSide() == side)
        .map(WordLexicalRelationEntity::getText)
        .toList();
  }

  private static List<String> senseTexts(List<SenseRequest> meanings) {
    return meanings.stream().map(SenseRequest::meaning).toList();
  }

  private static int boundLimit(Integer limit) {
    if (limit == null) {
      return DEFAULT_LIMIT;
    }
    if (limit < 1 || limit > MAX_LIMIT) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    return limit;
  }

  private static int boundOffset(Integer offset) {
    if (offset == null) {
      return 0;
    }
    if (offset < 0) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    return offset;
  }

  private static int pageIndex(Integer limit, Integer offset) {
    int size = boundLimit(limit);
    int start = boundOffset(offset);
    if (start % size != 0) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    return start / size;
  }

  private record AccessScope(boolean premium, String sourceLanguage, String targetLanguage) {}
}
