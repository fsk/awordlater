package life.awordlater.usage.controller;

import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.dto.response.UsageResponse;
import life.awordlater.usage.service.UsageService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class UsageController {

  private final UsageService usage;

  @GetMapping("/me")
  UsageResponse me(@AuthenticationPrincipal AccountPrincipal principal) {
    return usage.currentUsage(principal);
  }
}
