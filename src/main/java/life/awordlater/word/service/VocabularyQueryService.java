package life.awordlater.word.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.word.dto.request.VocabularyWordRequest;
import life.awordlater.word.dto.response.DuplicateWordResponse;
import life.awordlater.word.dto.response.ExampleResponse;
import life.awordlater.word.dto.response.SenseResponse;
import life.awordlater.word.dto.response.VocabularyPageResponse;
import life.awordlater.word.dto.response.VocabularyWordResponse;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.entity.WordExampleEntity;
import life.awordlater.word.entity.WordLexicalRelationEntity;
import life.awordlater.word.entity.WordSenseEntity;
import life.awordlater.word.mapper.VocabularyMapper;
import life.awordlater.word.model.LanguageSide;
import life.awordlater.word.model.LanguageTagPolicy;
import life.awordlater.word.model.LexicalRelationType;
import life.awordlater.word.model.WordNormalizationPolicy;
import life.awordlater.word.policy.RecycleRetentionPolicy;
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
public class VocabularyQueryService {

  static final int DEFAULT_LIMIT = 50;
  static final int MAX_LIMIT = 100;

  private final WordRepository words;
  private final WordSenseRepository senses;
  private final WordLexicalRelationRepository relations;
  private final WordExampleRepository examples;
  private final LanguagePairService languagePairs;
  private final EntitlementService entitlements;
  private final VocabularyMapper mapper;
  private final PersistenceExceptionClassifier persistence;
  private final Clock clock;

  public VocabularyPageResponse list(AccountPrincipal account, Integer limit, Integer offset) {
    return list(account, limit, offset, null);
  }

  public VocabularyPageResponse list(
      AccountPrincipal account, Integer limit, Integer offset, Boolean learned) {
    MembershipSnapshot membership = entitlements.resolve(account.id());
    LanguagePairService.AccessScope scope = languagePairs.accessScope(account.id(), membership);
    List<WordEntity> page =
        words.findAccessible(
            account.id(),
            scope.premium(),
            scope.sourceLanguage(),
            scope.targetLanguage(),
            learned,
            PageRequest.of(pageIndex(limit, offset), boundLimit(limit)));
    return new VocabularyPageResponse(toResponses(page), boundLimit(limit), boundOffset(offset));
  }

  public VocabularyWordResponse get(AccountPrincipal account, UUID wordId) {
    WordEntity word = requireOwned(account.id(), wordId);
    MembershipSnapshot membership = entitlements.resolve(account.id());
    if (word.recycled() || !languagePairs.accessible(account.id(), membership, word)) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    return toResponses(List.of(word)).getFirst();
  }

  public VocabularyPageResponse recycleBin(
      AccountPrincipal account, Integer limit, Integer offset) {
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    LanguagePairService.AccessScope scope = languagePairs.accessScope(account.id(), membership);
    List<WordEntity> page =
        words.findAccessibleRecycled(
            account.id(),
            scope.premium(),
            scope.sourceLanguage(),
            scope.targetLanguage(),
            RecycleRetentionPolicy.cutoff(now),
            PageRequest.of(pageIndex(limit, offset), boundLimit(limit)));
    return new VocabularyPageResponse(toResponses(page), boundLimit(limit), boundOffset(offset));
  }

  public DuplicateWordResponse lookupDuplicate(
      AccountPrincipal account, String word, String sourceLanguage, String targetLanguage) {
    String source = LanguageTagPolicy.canonicalize(sourceLanguage);
    String target = LanguageTagPolicy.canonicalize(targetLanguage);
    String normalized =
        WordNormalizationPolicy.normalize(WordNormalizationPolicy.display(word), source);
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    return words
        .findByOwnerIdAndNormalizedWordAndSourceLanguageAndTargetLanguage(
            account.id(), normalized, source, target)
        .filter(
            existing ->
                languagePairs.accessible(account.id(), membership, existing)
                    && (!existing.recycled()
                        || RecycleRetentionPolicy.restorable(existing.getDeletedAt(), now)))
        .map(
            existing ->
                new DuplicateWordResponse(
                    existing.recycled() ? "WORD_IN_RECYCLE_BIN" : "WORD_ALREADY_EXISTS",
                    existing.getId(),
                    existing.recycled()))
        .orElse(null);
  }

  public DuplicateWordResponse lookupDuplicate(
      AccountPrincipal account, VocabularyWordRequest request) {
    return lookupDuplicate(
        account, request.word(), request.sourceLanguage(), request.targetLanguage());
  }

  public boolean duplicateConstraint(DataIntegrityViolationException exception) {
    return persistence.duplicateWord(exception);
  }

  public List<UUID> eligiblePlanWordIds(UUID ownerId, MembershipSnapshot membership) {
    boolean premium = membership.limits().languagePairs().isUnlimited();
    LanguagePairService.AccessScope scope = languagePairs.accessScope(ownerId, membership);
    return words.findEligiblePlanIds(
        ownerId,
        premium,
        scope.selectionRequired(),
        scope.sourceLanguage(),
        scope.targetLanguage());
  }

  public List<VocabularyWordResponse> toResponses(List<WordEntity> page) {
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
                  sensesByWord.getOrDefault(word.getId(), List.of()), relationRows, exampleRows)));
    }
    return mapped;
  }

  WordEntity requireOwned(UUID ownerId, UUID wordId) {
    return words
        .findByIdAndOwnerId(wordId, ownerId)
        .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
  }

  private List<SenseResponse> senseResponses(
      List<WordSenseEntity> senseRows,
      List<WordLexicalRelationEntity> relationRows,
      List<WordExampleEntity> exampleRows) {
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
                  .toList(),
              sense.getPartOfSpeech()));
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

  static int boundLimit(Integer limit) {
    if (limit == null) {
      return DEFAULT_LIMIT;
    }
    if (limit < 1 || limit > MAX_LIMIT) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    return limit;
  }

  static int boundOffset(Integer offset) {
    if (offset == null) {
      return 0;
    }
    if (offset < 0) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    return offset;
  }

  static int pageIndex(Integer limit, Integer offset) {
    int size = boundLimit(limit);
    int start = boundOffset(offset);
    if (start % size != 0) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    return start / size;
  }
}
