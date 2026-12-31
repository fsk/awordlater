package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.provider.MockPaymentProvider;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionPurchaseRequestService;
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
  MutableClockConfiguration.class,
  SubscriptionCoverageQueryMeasurementIT.SqlCaptureConfiguration.class
})
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class SubscriptionCoverageQueryMeasurementIT {

  private static final Logger LOG =
      LoggerFactory.getLogger(SubscriptionCoverageQueryMeasurementIT.class);

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionService subscriptions;
  @Autowired SubscriptionPurchaseRequestService purchaseRequests;
  @Autowired EntitlementService entitlements;
  @Autowired MockPaymentProvider mockPayments;
  @Autowired TransactionTemplate transactions;
  @Autowired DataSource dataSource;
  @Autowired JdbcTemplate jdbc;
  @Autowired MutableClockConfiguration.MutableClock clock;

  @BeforeEach
  void resetClock() {
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
  }

  @Test
  void measuresRefundAndEntitlementQueriesAcrossPaymentHistorySizes() {
    for (int payments : List.of(1, 12, 60, 120, 500)) {
      History history = history(payments);
      SqlStatementCapture capture = sql();
      capture.clear();
      long refundStarted = System.nanoTime();
      subscriptions.refundFull(history.ownerId(), history.latestPayment());
      long refundNanos = System.nanoTime() - refundStarted;
      QueryCounts refundCounts = counts(capture);

      capture.clear();
      entitlements.resolve(history.ownerId());
      entitlements.resolve(history.ownerId());
      long entitlementStarted = System.nanoTime();
      entitlements.resolve(history.ownerId());
      long entitlementNanos = System.nanoTime() - entitlementStarted;
      QueryCounts entitlementCounts = counts(capture);

      LOG.info(
          "MEASURE payments={} refundPrepared={} refundPaymentSelects={} refundRefundSelects={} refundNanos={} entitlementPrepared={} entitlementPaymentSelects={} entitlementNanos={}",
          payments,
          refundCounts.prepared(),
          refundCounts.paymentSelects(),
          refundCounts.refundSelects(),
          refundNanos,
          entitlementCounts.prepared(),
          entitlementCounts.paymentSelects(),
          entitlementNanos);
      assertThat(history.paymentCount()).isEqualTo(payments);
      assertThat(refundCounts.paymentSelects()).isLessThanOrEqualTo(6);
      assertThat(refundCounts.refundSelects()).isLessThanOrEqualTo(3);
      assertThat(refundCounts.prepared()).isLessThanOrEqualTo(25);
      if (payments == 60) {
        logCoveringPeriodPlan(history.ownerId());
      }
    }
  }

  @Test
  void measuresFullyRefundedPaymentCountAcrossHistorySizes() {
    int previousPrepared = -1;
    for (int payments : List.of(1, 12, 60, 120, 500)) {
      History history = history(payments);
      Instant expiresAt =
          jdbc.queryForObject(
              "select expires_at from subscriptions where owner_id = ?",
              (rs, row) -> rs.getTimestamp(1).toInstant(),
              history.ownerId());
      clock.setInstant(expiresAt);
      SqlStatementCapture capture = sql();
      capture.clear();
      long started = System.nanoTime();
      subscriptions.captureRenewal(history.ownerId());
      long nanos = System.nanoTime() - started;
      QueryCounts counts = counts(capture);
      LOG.info(
          "MEASURE fullyRefunded payments={} prepared={} paymentSelects={} refundSelects={} nanos={}",
          payments,
          counts.prepared(),
          counts.paymentSelects(),
          counts.refundSelects(),
          nanos);
      assertThat(counts.paymentSelects()).isLessThanOrEqualTo(4);
      assertThat(counts.refundSelects()).isLessThanOrEqualTo(3);
      if (previousPrepared >= 0) {
        assertThat(counts.prepared()).isEqualTo(previousPrepared);
      }
      previousPrepared = counts.prepared();
    }
  }

  @Test
  void measuresConcurrentIdenticalPurchasePolling() throws Exception {
    measureConcurrentPurchases(2);
    measureConcurrentPurchases(8);
    measureConcurrentPurchases(20);
  }

  private void measureConcurrentPurchases(int workers) throws Exception {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    SqlStatementCapture capture = sql();
    int beforeCharges = mockPayments.chargeCount();
    int beforeInvocations = mockPayments.purchaseInvocations();
    capture.clear();
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<String>> futures = new ArrayList<>();
    for (int i = 0; i < workers; i++) {
      futures.add(
          pool.submit(
              () -> {
                start.await(5, TimeUnit.SECONDS);
                try {
                  return subscriptions
                      .purchase(ownerId, "poll-" + ownerId, SubscriptionPlan.MONTHLY)
                      .outcome()
                      .name();
                } catch (life.awordlater.shared.exception.BusinessException exception) {
                  return exception.errorCode().name();
                } catch (RuntimeException exception) {
                  return exception.getClass().getSimpleName();
                }
              }));
    }
    start.countDown();
    List<String> outcomes = new ArrayList<>();
    for (Future<String> future : futures) {
      outcomes.add(future.get(10, TimeUnit.SECONDS));
    }
    pool.shutdownNow();
    QueryCounts counts = counts(capture);
    LOG.info(
        "MEASURE concurrentPurchase workers={} outcomes={} prepared={} writeLocks={} readLocks={} charges={} invocations={}",
        workers,
        outcomes,
        counts.prepared(),
        capture.accountWriteLockCount(),
        capture.accountReadLockCount(),
        mockPayments.chargeCount() - beforeCharges,
        mockPayments.purchaseInvocations() - beforeInvocations);
    assertThat(mockPayments.chargeCount() - beforeCharges).isEqualTo(1);
    assertThat(mockPayments.purchaseInvocations() - beforeInvocations).isEqualTo(1);
    assertThat(outcomes.stream().filter("APPLIED"::equals).count()).isEqualTo(1);
    assertThat(outcomes.stream().filter("REPLAYED"::equals).count()).isEqualTo(workers - 1);
  }

  @Test
  void statusPollingDoesNotAcquireAccountWriteLocks() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    subscriptions.purchase(ownerId, "ready-" + ownerId, SubscriptionPlan.MONTHLY);
    SqlStatementCapture capture = sql();
    capture.clear();
    entitlements.resolve(ownerId);
    QueryCounts entitlement = counts(capture);
    assertThat(capture.accountWriteLockCount()).isZero();
    assertThat(entitlement.prepared()).isLessThanOrEqualTo(4);

    UUID waiter = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    var reserved =
        purchaseRequests.reserve(
            new PurchaseRequest(waiter, "wait-" + waiter, SubscriptionPlan.MONTHLY));
    purchaseRequests.claim(waiter, "wait-" + waiter, reserved.getAttemptId());
    capture.clear();
    purchaseRequests.awaitCharge(waiter, "wait-" + waiter);
    purchaseRequests.awaitCharge(waiter, "wait-" + waiter);
    purchaseRequests.awaitCharge(waiter, "wait-" + waiter);
    LOG.info(
        "MEASURE awaitCharge prepared={} writeLocks={} readLocks={}",
        capture.preparedStatements(),
        capture.accountWriteLockCount(),
        capture.accountReadLockCount());
    assertThat(capture.accountWriteLockCount()).isZero();
    assertThat(capture.preparedStatements()).isLessThanOrEqualTo(3);
  }

  private History history(int payments) {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    subscriptions.purchase(ownerId, "hist-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant end =
        jdbc.queryForObject(
            "select expires_at from subscriptions where owner_id = ?",
            (rs, row) -> rs.getTimestamp(1).toInstant(),
            ownerId);
    for (int i = 1; i < payments; i++) {
      clock.setInstant(end);
      subscriptions.renew(ownerId);
      end =
          jdbc.queryForObject(
              "select expires_at from subscriptions where owner_id = ?",
              (rs, row) -> rs.getTimestamp(1).toInstant(),
              ownerId);
    }
    if (payments >= 12) {
      String first =
          jdbc.queryForObject(
              """
              select provider_transaction_id from subscription_transactions
              where owner_id = ? and event_type = 'PURCHASE_SUCCEEDED' and status = 'APPLIED'
              """,
              String.class,
              ownerId);
      subscriptions.refundPartial(ownerId, first, "seed-part-" + ownerId, "1.0000");
    }
    if (payments >= 60) {
      String second =
          jdbc.queryForObject(
              """
              select provider_transaction_id from subscription_transactions
              where owner_id = ? and event_type = 'RENEWAL_SUCCEEDED' and status = 'APPLIED'
              order by coverage_start_at asc
              limit 1
              """,
              String.class,
              ownerId);
      subscriptions.refundFull(ownerId, second);
    }
    String latest =
        jdbc.queryForObject(
            """
            select provider_transaction_id from subscription_transactions
            where owner_id = ? and status = 'APPLIED'
              and event_type in ('PURCHASE_SUCCEEDED', 'RENEWAL_SUCCEEDED')
            order by coverage_start_at desc
            limit 1
            """,
            String.class,
            ownerId);
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscription_transactions
            where owner_id = ? and status = 'APPLIED'
              and event_type in ('PURCHASE_SUCCEEDED', 'RENEWAL_SUCCEEDED')
            """,
            Integer.class,
            ownerId);
    return new History(ownerId, latest, count == null ? 0 : count);
  }

  private void logCoveringPeriodPlan(UUID ownerId) {
    UUID subscriptionId =
        jdbc.queryForObject(
            """
            select id from subscriptions
            where owner_id = ? and status in ('ACTIVE', 'GRACE_PERIOD')
            """,
            UUID.class,
            ownerId);
    List<String> plan =
        jdbc.query(
            """
            explain analyze
            select payment.purchased_plan, payment.coverage_start_at, payment.coverage_end_at
            from subscription_transactions payment
            where payment.subscription_id = ?
              and payment.status = 'APPLIED'
              and payment.event_type in (
                  'PURCHASE_SUCCEEDED', 'RENEWAL_SUCCEEDED', 'LIFETIME_ACTIVATED')
              and payment.coverage_start_at is not null
              and payment.coverage_start_at <= ?
              and (payment.coverage_end_at is null or payment.coverage_end_at > ?)
            order by payment.coverage_start_at, payment.id
            limit 1
            """,
            (rs, row) -> rs.getString(1),
            subscriptionId,
            java.sql.Timestamp.from(clock.instant()),
            java.sql.Timestamp.from(clock.instant()));
    LOG.info("MEASURE explainAnalyze coveringPeriod paymentsOwner={} plan={}", ownerId, plan);
  }

  private QueryCounts counts(SqlStatementCapture capture) {
    List<String> statements =
        capture.statements().stream().map(SqlStatementCapture::normalize).toList();
    int paymentSelects =
        (int)
            statements.stream()
                .filter(
                    statement ->
                        statement.startsWith("select ")
                            && statement.contains(" from subscription_transactions ")
                            && (statement.contains("purchase_succeeded")
                                || statement.contains("renewal_succeeded")
                                || statement.contains("lifetime_activated")
                                || statement.contains("event_type in")))
                .count();
    int refundSelects =
        (int)
            statements.stream()
                .filter(
                    statement ->
                        statement.startsWith("select ")
                            && statement.contains(" from subscription_transactions ")
                            && (statement.contains("sum(") || statement.contains("refund")))
                .count();
    return new QueryCounts(capture.preparedStatements(), paymentSelects, refundSelects);
  }

  private SqlStatementCapture sql() {
    return (SqlStatementCapture) dataSource;
  }

  private record History(UUID ownerId, String latestPayment, int paymentCount) {}

  private record QueryCounts(int prepared, int paymentSelects, int refundSelects) {}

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
