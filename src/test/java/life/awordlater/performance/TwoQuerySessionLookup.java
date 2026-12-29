package life.awordlater.performance;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.repository.SessionRepository;
import life.awordlater.shared.security.AccountPrincipal;
import org.springframework.transaction.annotation.Transactional;

public class TwoQuerySessionLookup {

  private final SessionRepository sessions;
  private final AccountRepository accounts;

  TwoQuerySessionLookup(SessionRepository sessions, AccountRepository accounts) {
    this.sessions = sessions;
    this.accounts = accounts;
  }

  @Transactional(readOnly = true)
  public Optional<AccountPrincipal> findActiveByTokenDigest(String tokenDigest, Instant now) {
    return sessions
        .findByTokenDigestAndExpiresAtAfter(tokenDigest, now)
        .flatMap(
            session ->
                accounts
                    .findById(session.getOwnerId())
                    .map(
                        account ->
                            new AccountPrincipal(
                                account.getId(),
                                ZoneId.of(account.getTimeZone()),
                                account.isPremium())));
  }
}
