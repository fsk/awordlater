package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.FixedClockConfiguration;
import life.awordlater.account.mapper.SessionMapper;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.repository.SessionRepository;
import life.awordlater.account.service.SessionAccountLookup;
import life.awordlater.device.DevicePersistenceFixtures;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import({FixedClockConfiguration.class, SessionLookupBenchmarkConfiguration.class})
class SessionLookupEquivalenceIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired SessionAccountLookup current;
  @Autowired TwoQuerySessionLookup previous;
  @Autowired SessionRepository sessions;
  @Autowired SessionMapper sessionMapper;
  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @Test
  void bothLookupsAreTransactionalAndReturnEquivalentResults() {
    assertThat(AopUtils.isAopProxy(current) || AopUtils.isCglibProxy(current)).isTrue();
    assertThat(AopUtils.isAopProxy(previous) || AopUtils.isCglibProxy(previous)).isTrue();

    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, "Europe/Istanbul", false);
    String valid = "a".repeat(64);
    String expired = "b".repeat(64);
    insertSession(account.id(), valid, FixedClockConfiguration.NOW.plusSeconds(60));
    insertSession(account.id(), expired, FixedClockConfiguration.NOW);

    Instant now = FixedClockConfiguration.NOW;
    assertThat(current.findActiveByTokenDigest(valid, now))
        .isEqualTo(previous.findActiveByTokenDigest(valid, now))
        .contains(account);
    assertThat(current.findActiveByTokenDigest(expired, now)).isEmpty();
    assertThat(previous.findActiveByTokenDigest(expired, now)).isEmpty();
    assertThat(current.findActiveByTokenDigest("d".repeat(64), now)).isEmpty();
    assertThat(previous.findActiveByTokenDigest("d".repeat(64), now)).isEmpty();

    jdbc.update("delete from accounts where id = ?", account.id());
    assertThat(current.findActiveByTokenDigest(valid, now)).isEmpty();
    assertThat(previous.findActiveByTokenDigest(valid, now)).isEmpty();
  }

  private void insertSession(UUID ownerId, String digest, Instant expiresAt) {
    UUID deviceId =
        DevicePersistenceFixtures.insertDevice(jdbc, ownerId, FixedClockConfiguration.NOW);
    transactions.executeWithoutResult(
        status -> sessions.save(sessionMapper.toEntity(ownerId, digest, expiresAt, deviceId)));
  }
}
