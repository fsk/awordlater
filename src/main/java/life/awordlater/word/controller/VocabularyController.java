package life.awordlater.word.controller;

import jakarta.validation.Valid;
import java.util.UUID;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.word.dto.request.LanguagePairRetainRequest;
import life.awordlater.word.dto.request.VocabularyWordRequest;
import life.awordlater.word.dto.request.VocabularyWordUpdateRequest;
import life.awordlater.word.dto.response.DuplicateWordResponse;
import life.awordlater.word.dto.response.LanguagePairStatusResponse;
import life.awordlater.word.dto.response.VocabularyPageResponse;
import life.awordlater.word.dto.response.VocabularyWordResponse;
import life.awordlater.word.service.DuplicateWordException;
import life.awordlater.word.service.LanguagePairService;
import life.awordlater.word.service.RecycleBinService;
import life.awordlater.word.service.VocabularyQueryService;
import life.awordlater.word.service.VocabularyService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class VocabularyController {

  private final VocabularyService vocabulary;
  private final VocabularyQueryService queries;
  private final RecycleBinService recycleBin;
  private final LanguagePairService languagePairs;

  @GetMapping("/words")
  VocabularyPageResponse list(
      @AuthenticationPrincipal AccountPrincipal principal,
      @RequestParam(required = false) Integer limit,
      @RequestParam(required = false) Integer offset,
      @RequestParam(required = false) Boolean learned) {
    return queries.list(principal, limit, offset, learned);
  }

  @GetMapping("/words/recycle-bin")
  VocabularyPageResponse recycleBin(
      @AuthenticationPrincipal AccountPrincipal principal,
      @RequestParam(required = false) Integer limit,
      @RequestParam(required = false) Integer offset) {
    return queries.recycleBin(principal, limit, offset);
  }

  @GetMapping("/words/{wordId}")
  VocabularyWordResponse get(
      @AuthenticationPrincipal AccountPrincipal principal, @PathVariable UUID wordId) {
    return queries.get(principal, wordId);
  }

  @PostMapping("/words")
  ResponseEntity<Object> add(
      @AuthenticationPrincipal AccountPrincipal principal,
      @Valid @RequestBody VocabularyWordRequest request) {
    try {
      return ResponseEntity.status(HttpStatus.CREATED).body(vocabulary.add(principal, request));
    } catch (DuplicateWordException exception) {
      return ResponseEntity.status(HttpStatus.CONFLICT).body(exception.response());
    } catch (DataIntegrityViolationException exception) {
      return duplicateConflict(
          principal, request.word(), request.sourceLanguage(), request.targetLanguage(), exception);
    }
  }

  @PutMapping("/words/{wordId}")
  ResponseEntity<Object> edit(
      @AuthenticationPrincipal AccountPrincipal principal,
      @PathVariable UUID wordId,
      @Valid @RequestBody VocabularyWordUpdateRequest request) {
    try {
      return ResponseEntity.ok(vocabulary.edit(principal, wordId, request));
    } catch (DuplicateWordException exception) {
      return ResponseEntity.status(HttpStatus.CONFLICT).body(exception.response());
    } catch (DataIntegrityViolationException exception) {
      return duplicateConflict(
          principal, request.word(), request.sourceLanguage(), request.targetLanguage(), exception);
    }
  }

  @DeleteMapping("/words/{wordId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void recycle(@AuthenticationPrincipal AccountPrincipal principal, @PathVariable UUID wordId) {
    recycleBin.recycle(principal, wordId);
  }

  @PostMapping("/words/{wordId}/restore")
  VocabularyWordResponse restore(
      @AuthenticationPrincipal AccountPrincipal principal, @PathVariable UUID wordId) {
    return recycleBin.restore(principal, wordId);
  }

  @DeleteMapping("/words/{wordId}/permanent")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void permanent(@AuthenticationPrincipal AccountPrincipal principal, @PathVariable UUID wordId) {
    recycleBin.permanentlyDelete(principal, wordId);
  }

  @GetMapping("/me/language-pair")
  LanguagePairStatusResponse languagePair(@AuthenticationPrincipal AccountPrincipal principal) {
    return languagePairs.status(principal);
  }

  @PostMapping("/me/language-pair")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void retain(
      @AuthenticationPrincipal AccountPrincipal principal,
      @Valid @RequestBody LanguagePairRetainRequest request) {
    languagePairs.retainPair(principal, request);
  }

  private ResponseEntity<Object> duplicateConflict(
      AccountPrincipal principal,
      String word,
      String sourceLanguage,
      String targetLanguage,
      DataIntegrityViolationException exception) {
    if (!queries.duplicateConstraint(exception)) {
      throw exception;
    }
    DuplicateWordResponse duplicate =
        queries.lookupDuplicate(principal, word, sourceLanguage, targetLanguage);
    if (duplicate == null) {
      throw exception;
    }
    return ResponseEntity.status(HttpStatus.CONFLICT).body(duplicate);
  }
}
