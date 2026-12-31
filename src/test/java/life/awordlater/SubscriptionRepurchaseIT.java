package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import life.awordlater.subscription.provider.MockPaymentProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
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
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
@Import(MutableClockConfiguration.class)
class SubscriptionRepurchaseIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionService subscriptions;
  @Autowired SubscriptionRepository subscriptionRows;
  @Autowired EntitlementService entitlements;
  @Autowired MockPaymentProvider mockPayments;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired MutableClockConfiguration.MutableClock clock;

  @BeforeEach
  void resetClock() {
    clock.setInstant(Instant.parse("2026-01-01T12:00:00Z"));
  }

  @Test
  void fullRefundFollowedByLegitimateRepurchaseCreatesADistinctPayment() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "jan-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant januaryStart = occupying(ownerId).getStartedAt();
    Instant februaryStart = occupying(ownerId).getExpiresAt();
    clock.setInstant(februaryStart.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    Instant februaryEnd = occupying(ownerId).getExpiresAt();
    String originalFebruary = latestRenewal(ownerId);
    String originalEvent = latestRenewalEvent(ownerId);
    clock.setInstant(februaryStart.minusSeconds(24 * 60 * 60));
    subscriptions.refundFull(ownerId, originalFebruary);
    assertThat(refundedAmount(ownerId, originalFebruary)).isEqualByComparingTo("9.9900");
    assertPremium(ownerId, januaryStart.plusSeconds(60), true);
    clock.setInstant(februaryStart);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();

    int paymentsBefore = paymentCount(ownerId);
    var repurchase = subscriptions.renew(ownerId);
    String purchasedFebruary = latestRenewal(ownerId);
    String purchasedEvent = latestRenewalEvent(ownerId);

    assertThat(repurchase.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(paymentCount(ownerId)).isEqualTo(paymentsBefore + 1);
    assertThat(purchasedFebruary).isNotEqualTo(originalFebruary);
    assertThat(purchasedEvent).isNotEqualTo(originalEvent);
    assertThat(refundedAmount(ownerId, originalFebruary)).isEqualByComparingTo("9.9900");
    assertThat(appliedAmount(ownerId, purchasedFebruary)).isEqualByComparingTo("9.9900");
    assertThat(unrefundedPaymentsForPeriod(ownerId, februaryStart, februaryEnd)).isEqualTo(1);
    assertThat(occupying(ownerId).getCurrentPeriodStart()).isEqualTo(februaryStart);
    assertThat(occupying(ownerId).getExpiresAt()).isEqualTo(februaryEnd);
    assertPremium(ownerId, februaryStart, true);
    assertPremium(ownerId, februaryEnd.minusNanos(1_000), true);
    clock.setInstant(februaryEnd);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();

    var replay = subscriptions.apply(ownerId, storedRenewal(ownerId, purchasedEvent));
    assertThat(replay.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(unrefundedPaymentsForPeriod(ownerId, februaryStart, februaryEnd)).isEqualTo(1);
    assertThat(paymentCount(ownerId)).isEqualTo(paymentsBefore + 1);
  }

  @Test
  void partialRefundDoesNotAuthorizeASecondChargeForTheSamePeriod() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "part-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant februaryStart = occupying(ownerId).getExpiresAt();
    clock.setInstant(februaryStart.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    String february = latestRenewal(ownerId);
    Instant februaryEnd = occupying(ownerId).getExpiresAt();
    subscriptions.refundPartial(ownerId, february, "part-1", "1.0000");
    int payments = paymentCount(ownerId);
    var duplicate =
        subscriptions.apply(ownerId, storedRenewal(ownerId, latestRenewalEvent(ownerId)));
    assertThat(duplicate.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(paymentCount(ownerId)).isEqualTo(payments);
    assertThat(unrefundedPaymentsForPeriod(ownerId, februaryStart, februaryEnd)).isEqualTo(1);
    assertThat(refundedAmount(ownerId, february)).isEqualByComparingTo("1.0000");
  }

  @Test
  void duplicateOriginalPaymentAndRefundStayIdempotent() {
    UUID ownerId = owner();
    var purchased = subscriptions.purchase(ownerId, "dup-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant februaryStart = occupying(ownerId).getExpiresAt();
    clock.setInstant(februaryStart.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    String february = latestRenewal(ownerId);
    VerifiedPaymentEvent renewal = storedRenewal(ownerId, latestRenewalEvent(ownerId));
    subscriptions.refundFull(ownerId, february);
    int refunds = refundCount(ownerId);
    assertThat(subscriptions.refundFull(ownerId, february).outcome())
        .isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(refundCount(ownerId)).isEqualTo(refunds);
    assertThat(subscriptions.apply(ownerId, renewal).outcome())
        .isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(purchased.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(paymentCount(ownerId)).isEqualTo(2);
  }

  @Test
  void concurrentRepurchaseAttemptsCreateOneNewPayment() throws Exception {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "con-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant februaryStart = occupying(ownerId).getExpiresAt();
    clock.setInstant(februaryStart.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    Instant februaryEnd = occupying(ownerId).getExpiresAt();
    String original = latestRenewal(ownerId);
    subscriptions.refundFull(ownerId, original);
    clock.setInstant(februaryStart);
    int paymentsBefore = paymentCount(ownerId);

    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    Future<String> first = pool.submit(() -> renewOutcome(start, ownerId));
    Future<String> second = pool.submit(() -> renewOutcome(start, ownerId));
    start.countDown();
    List<String> outcomes =
        List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
    pool.shutdownNow();

    assertThat(outcomes.stream().filter("APPLIED"::equals).count()).isEqualTo(1);
    assertThat(outcomes.stream().filter("REPLAYED"::equals).count()).isEqualTo(1);
    assertThat(paymentCount(ownerId)).isEqualTo(paymentsBefore + 1);
    assertThat(unrefundedPaymentsForPeriod(ownerId, februaryStart, februaryEnd)).isEqualTo(1);
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
    assertPremium(ownerId, februaryStart.plusSeconds(60), true);
  }

  @Test
  void restartedProviderReplaysTheSameAttemptAndRepurchaseUsesANewIdentity() {
    MockPaymentProvider restarted = new MockPaymentProvider(clock);
    Instant start = Instant.parse("2026-02-01T12:00:00Z");
    Instant end = Instant.parse("2026-03-01T12:00:00Z");
    VerifiedPaymentEvent original =
        mockPayments.renew("ps-restart", SubscriptionPlan.MONTHLY, start, end, "attempt-0");
    VerifiedPaymentEvent replayed =
        restarted.renew("ps-restart", SubscriptionPlan.MONTHLY, start, end, "attempt-0");
    VerifiedPaymentEvent repurchase =
        restarted.renew("ps-restart", SubscriptionPlan.MONTHLY, start, end, "attempt-1");
    assertThat(replayed.providerTransactionId()).isEqualTo(original.providerTransactionId());
    assertThat(replayed.providerEventId()).isEqualTo(original.providerEventId());
    assertThat(repurchase.providerTransactionId()).isNotEqualTo(original.providerTransactionId());
  }

  @Test
  void repurchaseFollowedByAnotherRefundRemovesOnlyTheNewPeriod() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "again-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant januaryStart = occupying(ownerId).getStartedAt();
    Instant februaryStart = occupying(ownerId).getExpiresAt();
    clock.setInstant(februaryStart.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    String original = latestRenewal(ownerId);
    subscriptions.refundFull(ownerId, original);
    clock.setInstant(februaryStart);
    subscriptions.renew(ownerId);
    String repurchase = latestRenewal(ownerId);
    subscriptions.refundFull(ownerId, repurchase);
    assertPremium(ownerId, januaryStart.plusSeconds(60), true);
    clock.setInstant(februaryStart.plusSeconds(60));
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    assertThat(refundedAmount(ownerId, original)).isEqualByComparingTo("9.9900");
    assertThat(refundedAmount(ownerId, repurchase)).isEqualByComparingTo("9.9900");
  }

  private String renewOutcome(CountDownLatch start, UUID ownerId) throws InterruptedException {
    start.await(5, TimeUnit.SECONDS);
    try {
      return subscriptions.renew(ownerId).outcome().name();
    } catch (BusinessException exception) {
      return exception.errorCode().name();
    }
  }

  private void assertPremium(UUID ownerId, Instant at, boolean expected) {
    clock.setInstant(at);
    assertThat(entitlements.resolve(ownerId).isPremium()).isEqualTo(expected);
  }

  private UUID owner() {
    return SubscriptionPersistenceSupport.createAccount(transactions, accounts);
  }

  private SubscriptionEntity occupying(UUID ownerId) {
    return transactions.execute(
        status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
  }

  private String latestRenewal(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select provider_transaction_id from subscription_transactions
        where owner_id = ? and event_type = 'RENEWAL_SUCCEEDED' and status = 'APPLIED'
        order by recorded_at desc, id desc
        limit 1
        """,
        String.class,
        ownerId);
  }

  private VerifiedPaymentEvent storedRenewal(UUID ownerId, String eventId) {
    return jdbc.queryForObject(
        """
        select provider_event_id, provider_subscription_id, provider_transaction_id,
               occurred_at, coverage_start_at, coverage_end_at, amount, currency, purchased_plan
        from subscription_transactions
        where owner_id = ? and provider_event_id = ?
        """,
        (rs, row) ->
            new VerifiedPaymentEvent(
                SubscriptionProvider.MOCK,
                rs.getString("provider_event_id"),
                rs.getString("provider_subscription_id"),
                rs.getString("provider_transaction_id"),
                null,
                SubscriptionEventType.RENEWAL_SUCCEEDED,
                SubscriptionPlan.valueOf(rs.getString("purchased_plan")),
                rs.getTimestamp("occurred_at").toInstant(),
                rs.getTimestamp("coverage_start_at").toInstant(),
                rs.getTimestamp("coverage_end_at").toInstant(),
                rs.getBigDecimal("amount"),
                rs.getString("currency")),
        ownerId,
        eventId);
  }

  private String latestRenewalEvent(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select provider_event_id from subscription_transactions
        where owner_id = ? and event_type = 'RENEWAL_SUCCEEDED' and status = 'APPLIED'
        order by recorded_at desc, id desc
        limit 1
        """,
        String.class,
        ownerId);
  }

  private int paymentCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscription_transactions
            where owner_id = ? and status = 'APPLIED'
              and event_type in ('PURCHASE_SUCCEEDED', 'RENEWAL_SUCCEEDED', 'LIFETIME_ACTIVATED')
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private int refundCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscription_transactions
            where owner_id = ? and status = 'APPLIED'
              and event_type in ('REFUND_FULL', 'REFUND_PARTIAL')
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private int occupyingCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscriptions
            where owner_id = ? and status in ('ACTIVE', 'GRACE_PERIOD')
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private int unrefundedPaymentsForPeriod(UUID ownerId, Instant start, Instant end) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscription_transactions payment
            where payment.owner_id = ?
              and payment.status = 'APPLIED'
              and payment.event_type in ('PURCHASE_SUCCEEDED', 'RENEWAL_SUCCEEDED')
              and payment.coverage_start_at = ?
              and payment.coverage_end_at = ?
              and coalesce((
                    select sum(refund.amount)
                    from subscription_transactions refund
                    where refund.original_transaction_id = payment.id
                      and refund.status = 'APPLIED'
                      and refund.event_type in ('REFUND_FULL', 'REFUND_PARTIAL')
                  ), 0) < payment.amount
            """,
            Integer.class,
            ownerId,
            java.sql.Timestamp.from(start),
            java.sql.Timestamp.from(end));
    return count == null ? 0 : count;
  }

  private BigDecimal refundedAmount(UUID ownerId, String originalTransactionId) {
    return jdbc.queryForObject(
        """
        select coalesce(sum(refund.amount), 0)
        from subscription_transactions refund
        join subscription_transactions payment on payment.id = refund.original_transaction_id
        where payment.owner_id = ? and payment.provider_transaction_id = ?
          and refund.status = 'APPLIED'
        """,
        BigDecimal.class,
        ownerId,
        originalTransactionId);
  }

  private BigDecimal appliedAmount(UUID ownerId, String transactionId) {
    return jdbc.queryForObject(
        """
        select amount from subscription_transactions
        where owner_id = ? and provider_transaction_id = ? and status = 'APPLIED'
        """,
        BigDecimal.class,
        ownerId,
        transactionId);
  }
}
