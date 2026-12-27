package life.awordlater.account.controller;

import jakarta.validation.Valid;
import life.awordlater.account.dto.request.CredentialsRequest;
import life.awordlater.account.dto.response.TokenResponse;
import life.awordlater.account.service.AccountService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class AccountController {

  private final AccountService accounts;

  @PostMapping("/register")
  @ResponseStatus(HttpStatus.CREATED)
  TokenResponse register(@Valid @RequestBody CredentialsRequest input) {
    return accounts.register(input);
  }

  @PostMapping("/login")
  TokenResponse login(@Valid @RequestBody CredentialsRequest input) {
    return accounts.login(input);
  }

  @PostMapping("/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void logout(
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
    accounts.logout(authorization);
  }
}
