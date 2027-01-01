package life.awordlater.ai.controller;

import jakarta.validation.Valid;
import java.util.UUID;
import life.awordlater.ai.dto.request.DictionaryCompleteRequest;
import life.awordlater.ai.dto.request.DictionaryReportRequest;
import life.awordlater.ai.dto.response.AiUsageResponse;
import life.awordlater.ai.dto.response.DictionaryCompleteResponse;
import life.awordlater.ai.mapper.AiDictionaryMapper;
import life.awordlater.ai.service.AiDictionaryService;
import life.awordlater.ai.service.AiQuotaService;
import life.awordlater.ai.service.DictionaryReportService;
import life.awordlater.shared.security.AccountPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class AiDictionaryController {

  private final AiDictionaryService dictionary;
  private final DictionaryReportService reports;
  private final AiQuotaService quotas;
  private final AiDictionaryMapper mapper;

  @PostMapping("/ai/dictionary/complete")
  DictionaryCompleteResponse complete(
      @AuthenticationPrincipal AccountPrincipal principal,
      @Valid @RequestBody DictionaryCompleteRequest request) {
    return dictionary.complete(principal, request);
  }

  @PostMapping("/ai/dictionary/{dictionaryEntryId}/reports")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void report(
      @AuthenticationPrincipal AccountPrincipal principal,
      @PathVariable UUID dictionaryEntryId,
      @Valid @RequestBody DictionaryReportRequest request) {
    reports.report(principal, dictionaryEntryId, request);
  }

  @GetMapping("/me/ai-usage")
  AiUsageResponse usage(@AuthenticationPrincipal AccountPrincipal principal) {
    return mapper.toUsage(quotas.current(principal));
  }
}
