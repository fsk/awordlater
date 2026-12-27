package life.awordlater.word.controller;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.word.dto.request.WordRequest;
import life.awordlater.word.dto.response.WordResponse;
import life.awordlater.word.service.WordService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class WordController {

  private final WordService words;

  @GetMapping("/words")
  List<WordResponse> list(@AuthenticationPrincipal AccountPrincipal principal) {
    return words.list(principal);
  }

  @PostMapping("/words")
  @ResponseStatus(HttpStatus.CREATED)
  WordResponse add(
      @AuthenticationPrincipal AccountPrincipal principal,
      @Valid @RequestBody WordRequest request) {
    return words.add(principal, request);
  }

  @PutMapping("/words/{id}")
  WordResponse edit(
      @AuthenticationPrincipal AccountPrincipal principal,
      @PathVariable UUID id,
      @Valid @RequestBody WordRequest request) {
    return words.edit(principal, id, request);
  }

  @DeleteMapping("/words/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void remove(@AuthenticationPrincipal AccountPrincipal principal, @PathVariable UUID id) {
    words.remove(principal, id);
  }
}
