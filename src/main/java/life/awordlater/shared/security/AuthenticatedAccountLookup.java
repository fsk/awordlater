package life.awordlater.shared.security;

import java.time.Instant;
import java.util.Optional;

public interface AuthenticatedAccountLookup {

  Optional<AccountPrincipal> findActiveByTokenDigest(String tokenDigest, Instant now);
}
