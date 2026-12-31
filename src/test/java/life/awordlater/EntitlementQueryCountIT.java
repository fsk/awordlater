package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.Feature;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.usage.SqlStatementCapture;
import org.hibernate.Session;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
@Import({
  EntitlementClockConfiguration.class,
  EntitlementQueryCountIT.SqlCaptureConfiguration.class
})
@TestPropertySource(
    properties = {
      "spring.jpa.properties.hibernate.generate_statistics=true",
      "awordlater.payment.mock.enabled=true"
    })
class EntitlementQueryCountIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionRepository subscriptions;
  @Autowired EntitlementService entitlements;
  @Autowired TransactionTemplate transactions;
  @Autowired EntityManager entityManager;
  @Autowired DataSource dataSource;
  @Autowired JdbcTemplate jdbc;

  @Test
  void resolveIssuesOneSubscriptionSelectAndNoWritesOrAccountReads() {
    UUID free = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    assertSingleLookup(free, false);

    UUID monthly = persistMonthly("qc-m");
    assertSingleLookup(monthly, true);

    UUID yearlyOwner = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    persist(
        SubscriptionEntity.yearly(
            yearlyOwner,
            SubscriptionProvider.MOCK,
            "qc-y-" + yearlyOwner,
            SubscriptionPersistenceSupport.START,
            SubscriptionPersistenceSupport.YEAR_END));
    assertSingleLookup(yearlyOwner, true);

    UUID lifetimeOwner = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    persist(
        SubscriptionEntity.lifetime(
            lifetimeOwner,
            SubscriptionProvider.MOCK,
            "qc-l-" + lifetimeOwner,
            SubscriptionPersistenceSupport.START));
    assertSingleLookup(lifetimeOwner, true);

    UUID graceOwner = persistMonthly("qc-g");
    UUID graceId =
        jdbc.queryForObject(
            "select id from subscriptions where owner_id = ?", UUID.class, graceOwner);
    transactions.executeWithoutResult(
        status ->
            subscriptions
                .findById(graceId)
                .orElseThrow()
                .enterGracePeriod(SubscriptionPersistenceSupport.GRACE_END));
    assertSingleLookup(graceOwner, true);

    UUID expiredOwner = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    persist(
        SubscriptionEntity.monthly(
            expiredOwner,
            SubscriptionProvider.MOCK,
            "qc-e-" + expiredOwner,
            java.time.Instant.parse("2025-12-01T12:00:00Z"),
            java.time.Instant.parse("2026-01-01T12:00:00Z")));
    assertSingleLookup(expiredOwner, false);

    UUID historyOwner = persistMonthly("qc-h");
    SubscriptionPersistenceSupport.insertMonthly(
        jdbc, historyOwner, "EXPIRED", "qc-hx-" + historyOwner);
    assertSingleLookup(historyOwner, true);
  }

  private void assertSingleLookup(UUID ownerId, boolean premium) {
    transactions.executeWithoutResult(
        status -> {
          Statistics statistics =
              entityManager.unwrap(Session.class).getSessionFactory().getStatistics();
          statistics.clear();
          sql().clear();
          entityManager.clear();

          MembershipSnapshot snapshot = entitlements.resolve(ownerId);
          snapshot.isPremium();
          snapshot.hasFeature(Feature.OFFLINE_SYNC);
          snapshot.limits().dailyWordAdditions().allows(0, 1);
          snapshot.limits().allowedChallengeTargets();

          assertThat(snapshot.isPremium()).isEqualTo(premium);
          List<String> statements =
              sql().statements().stream().map(SqlStatementCapture::normalize).toList();
          List<String> subscriptionSelects =
              statements.stream()
                  .filter(
                      statement ->
                          statement.startsWith("select ")
                              && statement.contains(" from subscriptions "))
                  .toList();
          assertThat(subscriptionSelects).hasSize(1);
          List<String> coverageSelects =
              statements.stream()
                  .filter(
                      statement ->
                          statement.startsWith("select ")
                              && statement.contains(" from subscription_transactions "))
                  .toList();
          if (premium || occupyingPresent(ownerId)) {
            assertThat(coverageSelects).hasSize(1);
          } else {
            assertThat(coverageSelects).isEmpty();
          }
          assertThat(statements)
              .noneMatch(
                  statement ->
                      statement.contains(" from accounts ")
                          || statement.startsWith("insert ")
                          || statement.startsWith("update ")
                          || statement.startsWith("delete ")
                          || statement.contains(" for update")
                          || statement.contains(" for no key update"));
          assertThat(sql().logicalInserts()).isZero();
          assertThat(sql().logicalUpdates()).isZero();
          assertThat(sql().logicalDeletes()).isZero();
          assertThat(
                  statistics.getEntityStatistics(SubscriptionEntity.class.getName()).getLoadCount())
              .isLessThanOrEqualTo(1);
        });
  }

  private UUID persistMonthly(String prefix) {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    persist(SubscriptionPersistenceSupport.monthly(ownerId, prefix + "-" + ownerId));
    return ownerId;
  }

  private boolean occupyingPresent(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscriptions
            where owner_id = ? and status in ('ACTIVE', 'GRACE_PERIOD')
            """,
            Integer.class,
            ownerId);
    return count != null && count > 0;
  }

  private void persist(SubscriptionEntity entity) {
    UUID id = transactions.execute(status -> subscriptions.saveAndFlush(entity).getId());
    SubscriptionPersistenceSupport.insertPaidCoverage(
        jdbc,
        entity.getOwnerId(),
        id,
        entity.getPlan(),
        entity.getStartedAt(),
        entity.getExpiresAt());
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
          if (bean instanceof DataSource captured && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(captured);
          }
          return bean;
        }
      };
    }
  }
}
