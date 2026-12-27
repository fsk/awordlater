package life.awordlater.account.service;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.repository.SessionRepository;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.shared.security.AuthenticatedAccountLookup;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SessionAccountLookup implements AuthenticatedAccountLookup {

  private final SessionRepository sessions;
  private final AccountRepository accounts;

  @Override
  @Transactional(readOnly = true)
  public Optional<AccountPrincipal> findActiveByTokenDigest(String tokenDigest, Instant now) {
    return sessions
        .findByTokenDigestAndExpiresAtAfter(tokenDigest, now)
        .flatMap(session -> accounts.findById(session.getOwnerId()))
        .map(
            account ->
                new AccountPrincipal(
                    account.getId(), ZoneId.of(account.getTimeZone()), account.isPremium()));
  }
}
