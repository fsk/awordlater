package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.mapper.SessionMapper;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.repository.SessionRepository;
import life.awordlater.account.service.SessionAccountLookup;
import life.awordlater.device.DevicePersistenceFixtures;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.SqlStatementCapture;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import({FixedClockConfiguration.class, SessionAuthenticationIT.SqlCaptureConfiguration.class})
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class SessionAuthenticationIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired SessionAccountLookup lookup;
  @Autowired SessionRepository sessions;
  @Autowired SessionMapper sessionMapper;
  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;
  @Autowired EntityManagerFactory entityManagerFactory;

  @Test
  void validSessionReturnsPrincipalWithOneJoinQuery() {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, "Europe/Istanbul", false);
    String digest = "a".repeat(64);
    insertSession(account.id(), digest, FixedClockConfiguration.NOW.plusSeconds(60));
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    statistics.clear();
    sql().clear();

    var found = lookup.findActiveByTokenDigest(digest, FixedClockConfiguration.NOW);

    assertThat(found).contains(new AccountPrincipal(account.id(), account.zone()));
    assertThat(sql().statements()).hasSize(1);
    assertThat(statistics.getEntityStatistics(AccountEntity.class.getName()).getLoadCount())
        .isZero();
  }

  @Test
  void expiredAndMissingSessionsStayUnauthorized() {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    String expired = "b".repeat(64);
    insertSession(account.id(), expired, FixedClockConfiguration.NOW);

    assertThat(lookup.findActiveByTokenDigest(expired, FixedClockConfiguration.NOW)).isEmpty();
    assertThat(lookup.findActiveByTokenDigest("d".repeat(64), FixedClockConfiguration.NOW))
        .isEmpty();
  }

  @Test
  void deletedAccountInvalidatesRemainingAuthentication() {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    String digest = "c".repeat(64);
    insertSession(account.id(), digest, FixedClockConfiguration.NOW.plusSeconds(60));
    jdbc.update("delete from accounts where id = ?", account.id());

    assertThat(lookup.findActiveByTokenDigest(digest, FixedClockConfiguration.NOW)).isEmpty();
  }

  private void insertSession(UUID ownerId, String digest, Instant expiresAt) {
    UUID deviceId =
        DevicePersistenceFixtures.insertDevice(jdbc, ownerId, FixedClockConfiguration.NOW);
    transactions.executeWithoutResult(
        status -> sessions.save(sessionMapper.toEntity(ownerId, digest, expiresAt, deviceId)));
  }

  private SqlStatementCapture sql() {
    return (SqlStatementCapture) dataSource;
  }

  @TestConfiguration
  static class SqlCaptureConfiguration {
    @Bean
    static BeanPostProcessor sqlCaptureProcessor() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (bean instanceof DataSource candidate && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(candidate);
          }
          return bean;
        }
      };
    }
  }
}
