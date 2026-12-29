package life.awordlater.performance;

import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.repository.SessionRepository;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration
class SessionLookupBenchmarkConfiguration {

  @Bean
  TwoQuerySessionLookup twoQuerySessionLookup(
      SessionRepository sessions, AccountRepository accounts) {
    return new TwoQuerySessionLookup(sessions, accounts);
  }
}
