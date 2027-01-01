package life.awordlater.learning.controller;

import jakarta.validation.Valid;
import java.util.UUID;
import life.awordlater.learning.dto.request.AssessmentRequest;
import life.awordlater.learning.dto.request.LearnedStateRequest;
import life.awordlater.learning.dto.request.NextFlashcardRequest;
import life.awordlater.learning.dto.response.AssessmentResponse;
import life.awordlater.learning.dto.response.FlashcardResponse;
import life.awordlater.learning.dto.response.LearningHistoryPageResponse;
import life.awordlater.learning.dto.response.LearningProgressResponse;
import life.awordlater.learning.dto.response.WordProgressResponse;
import life.awordlater.learning.service.FlashcardService;
import life.awordlater.learning.service.LearnedWordService;
import life.awordlater.learning.service.LearningAssessmentService;
import life.awordlater.learning.service.LearningQueryService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.word.dto.response.VocabularyWordResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class LearningController {

  private final FlashcardService flashcards;
  private final LearningAssessmentService assessments;
  private final LearnedWordService learnedWords;
  private final LearningQueryService queries;

  @PostMapping("/learning/flashcards/next")
  FlashcardResponse next(
      @AuthenticationPrincipal AccountPrincipal principal,
      @Valid @RequestBody NextFlashcardRequest request) {
    return flashcards.next(principal, request);
  }

  @PostMapping("/learning/flashcards/{interactionId}/assessment")
  AssessmentResponse assess(
      @AuthenticationPrincipal AccountPrincipal principal,
      @PathVariable UUID interactionId,
      @Valid @RequestBody AssessmentRequest request) {
    return assessments.assess(principal, interactionId, request);
  }

  @GetMapping("/learning/progress")
  LearningProgressResponse progress(@AuthenticationPrincipal AccountPrincipal principal) {
    return queries.progress(principal);
  }

  @GetMapping("/learning/progress/{wordId}")
  WordProgressResponse wordProgress(
      @AuthenticationPrincipal AccountPrincipal principal, @PathVariable UUID wordId) {
    return queries.word(principal, wordId);
  }

  @GetMapping("/learning/history")
  LearningHistoryPageResponse history(
      @AuthenticationPrincipal AccountPrincipal principal,
      @RequestParam(required = false) Integer limit,
      @RequestParam(required = false) Integer offset) {
    return queries.history(principal, limit, offset);
  }

  @PutMapping("/words/{wordId}/learned")
  VocabularyWordResponse learned(
      @AuthenticationPrincipal AccountPrincipal principal,
      @PathVariable UUID wordId,
      @Valid @RequestBody LearnedStateRequest request) {
    return learnedWords.update(principal, wordId, request);
  }
}
