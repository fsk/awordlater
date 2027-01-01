package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.SqlStatementCapture;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.VocabularyFixtures;
import life.awordlater.word.service.VocabularyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
@Import({FixedClockConfiguration.class, MembershipSqlMeasurementIT.SqlCaptureConfiguration.class})
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class MembershipSqlMeasurementIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired UsageService usage;
  @Autowired VocabularyService words;
  @Autowired life.awordlater.word.service.VocabularyQueryService queries;
  @Autowired EntitlementService entitlements;
  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;

  @BeforeEach
  void clear() {
    sql().clear();
  }

  @Test
  void membershipReadsStayBoundedAndWordListingDoesNotResolveMembership() {
    AccountPrincipal free = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    sql().clear();
    usage.currentUsage(free);
    int freeMe = sql().preparedStatements();
    long freeMembership = membershipSelects();
    assertThat(freeMembership).isGreaterThanOrEqualTo(1);
    assertThat(sql().accountWriteLockCount()).isZero();

    AccountPrincipal premium =
        QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
    sql().clear();
    usage.currentUsage(premium);
    int premiumMe = sql().preparedStatements();
    long premiumMembership = membershipSelects();
    assertThat(premiumMe).isGreaterThanOrEqualTo(freeMe);
    assertThat(premiumMembership).isGreaterThanOrEqualTo(freeMembership);
    assertThat(sql().accountWriteLockCount()).isZero();

    sql().clear();
    queries.list(free, 50, 0, null);
    assertThat(membershipSelects()).isGreaterThanOrEqualTo(1);
    assertThat(sql().accountSelectCount()).isZero();

    sql().clear();
    words.add(free, VocabularyFixtures.word("Eventually", "Sonunda"));
    assertThat(sql().accountWriteLockCount()).isEqualTo(1);
    assertThat(membershipSelects()).isGreaterThanOrEqualTo(1);

    sql().clear();
    words.add(premium, VocabularyFixtures.word("Premium", "Ucretli"));
    assertThat(sql().accountWriteLockCount()).isEqualTo(1);

    sql().clear();
    entitlements.resolve(premium.id());
    long onePayment = membershipSelects();
    int onePaymentPrepared = sql().preparedStatements();
    insertHistory(premium.id(), 59);
    sql().clear();
    entitlements.resolve(premium.id());
    long sixty = membershipSelects();
    int sixtyPrepared = sql().preparedStatements();
    insertHistory(premium.id(), 440);
    sql().clear();
    entitlements.resolve(premium.id());
    long fiveHundred = membershipSelects();
    int fiveHundredPrepared = sql().preparedStatements();
    assertThat(sixty).isEqualTo(onePayment);
    assertThat(fiveHundred).isEqualTo(onePayment);
    assertThat(sixtyPrepared).isEqualTo(onePaymentPrepared);
    assertThat(fiveHundredPrepared).isEqualTo(onePaymentPrepared);

    System.out.printf(
        "MEMBERSHIP_SQL freeMe=%d premiumMe=%d freeMembership=%d premiumMembership=%d wordAddLocks=1 entitlementPrepared1=%d entitlementPrepared60=%d entitlementPrepared500=%d entitlementSelects=%d%n",
        freeMe,
        premiumMe,
        freeMembership,
        premiumMembership,
        onePaymentPrepared,
        sixtyPrepared,
        fiveHundredPrepared,
        onePayment);
  }

  private void insertHistory(UUID ownerId, int count) {
    UUID subscriptionId =
        jdbc.queryForObject("select id from subscriptions where owner_id = ?", UUID.class, ownerId);
    for (int index = 0; index < count; index++) {
      jdbc.update(
          """
          insert into subscription_transactions(
              id, owner_id, subscription_id, provider, provider_event_id, provider_transaction_id,
              event_fingerprint, event_origin, event_type, status, amount, currency,
              occurred_at, recorded_at)
          values (
              gen_random_uuid(), ?, ?, 'MOCK', null, null,
              repeat('b', 64), 'INTERNAL', 'AUTO_RENEW_DISABLED', 'APPLIED', null, null,
              timestamptz '2021-01-01 00:00:00+00', timestamptz '2021-01-01 00:00:00+00')
          """,
          ownerId,
          subscriptionId);
    }
  }

  private long membershipSelects() {
    return sql().statements().stream()
        .map(SqlStatementCapture::normalize)
        .filter(
            statement ->
                statement.contains(" from subscriptions ")
                    || statement.contains(" from subscription_transactions "))
        .count();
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
          if (bean instanceof DataSource dataSource && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(dataSource);
          }
          return bean;
        }
      };
    }
  }
}
