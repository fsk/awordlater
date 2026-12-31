package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionService;
import life.awordlater.usage.SqlStatementCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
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
  MutableClockConfiguration.class,
  SubscriptionLifecycleQueryCountIT.SqlCaptureConfiguration.class
})
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class SubscriptionLifecycleQueryCountIT {

  private static final Logger LOG =
      LoggerFactory.getLogger(SubscriptionLifecycleQueryCountIT.class);

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionService subscriptions;
  @Autowired SubscriptionRepository subscriptionRows;
  @Autowired EntitlementService entitlements;
  @Autowired TransactionTemplate transactions;
  @Autowired DataSource dataSource;
  @Autowired MutableClockConfiguration.MutableClock clock;
  @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

  @BeforeEach
  void resetClock() {
    clock.setInstant(java.time.Instant.parse("2026-01-15T12:00:00Z"));
  }

  @Test
  void measuresLifecycleSql() {
    SqlStatementCapture capture = (SqlStatementCapture) dataSource;
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);

    capture.clear();
    subscriptions.purchase(ownerId, "qc-" + ownerId, SubscriptionPlan.MONTHLY);
    int purchaseStatements = capture.preparedStatements();

    capture.clear();
    try {
      subscriptions.purchase(ownerId, "qc-dup-" + ownerId, SubscriptionPlan.MONTHLY);
    } catch (life.awordlater.shared.exception.BusinessException ignored) {
      // eligibility rejection is measured below
    }
    int rejectedPurchaseStatements = capture.preparedStatements();

    capture.clear();
    subscriptions.purchase(ownerId, "qc-" + ownerId, SubscriptionPlan.MONTHLY);
    int replayStatements = capture.preparedStatements();

    capture.clear();
    entitlements.resolve(ownerId);
    int entitlementStatements = capture.preparedStatements();
    long entitlementSubscriptionSelects =
        capture.statements().stream()
            .map(SqlStatementCapture::normalize)
            .filter(
                statement ->
                    statement.startsWith("select ") && statement.contains(" from subscriptions "))
            .count();
    long entitlementCoverageSelects =
        capture.statements().stream()
            .map(SqlStatementCapture::normalize)
            .filter(
                statement ->
                    statement.startsWith("select ")
                        && statement.contains(" from subscription_transactions "))
            .count();

    SubscriptionEntity occupying =
        transactions.execute(
            status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
    clock.setInstant(occupying.getExpiresAt());

    capture.clear();
    subscriptions.failRenewal(ownerId);
    int graceStatements = capture.preparedStatements();

    capture.clear();
    subscriptions.renew(ownerId);
    int renewalStatements = capture.preparedStatements();

    capture.clear();
    subscriptions.cancelAutoRenewal(ownerId);
    int cancellationStatements = capture.preparedStatements();

    capture.clear();
    subscriptions.refundPartial(
        ownerId,
        SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId),
        "qc-partial",
        "1.0000");
    int partialRefundStatements = capture.preparedStatements();

    capture.clear();
    subscriptions.purchase(ownerId, "qc-life-" + ownerId, SubscriptionPlan.LIFETIME);
    int lifetimeUpgradeStatements = capture.preparedStatements();

    capture.clear();
    subscriptions.refundFull(
        ownerId, SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId));
    int lifetimeRefundRestoreStatements = capture.preparedStatements();

    LOG.info(
        "SQL_COUNTS purchase={} rejectedPurchase={} replay={} entitlementPrepared={} entitlementSubscriptionSelects={} grace={} renewal={} cancellation={} partialRefund={} lifetimeUpgrade={} lifetimeRefundRestore={}",
        purchaseStatements,
        rejectedPurchaseStatements,
        replayStatements,
        entitlementStatements,
        entitlementSubscriptionSelects,
        graceStatements,
        renewalStatements,
        cancellationStatements,
        partialRefundStatements,
        lifetimeUpgradeStatements,
        lifetimeRefundRestoreStatements);

    assertThat(purchaseStatements).isPositive();
    assertThat(rejectedPurchaseStatements).isPositive();
    assertThat(replayStatements).isLessThan(purchaseStatements);
    assertThat(entitlementSubscriptionSelects).isEqualTo(1);
    assertThat(entitlementCoverageSelects).isEqualTo(1);
    assertThat(entitlementStatements).isEqualTo(2);
    assertThat(graceStatements).isPositive();
    assertThat(renewalStatements).isPositive();
    assertThat(cancellationStatements).isPositive();
    assertThat(partialRefundStatements).isPositive();
    assertThat(lifetimeUpgradeStatements).isPositive();
    assertThat(lifetimeRefundRestoreStatements).isPositive();
  }

  @TestConfiguration
  static class SqlCaptureConfiguration {
    @Bean
    static BeanPostProcessor sqlCapture() {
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
