package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionStatus;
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
class SubscriptionLifecycleIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionService subscriptions;
  @Autowired SubscriptionRepository subscriptionRows;
  @Autowired EntitlementService entitlements;
  @Autowired MockPaymentProvider mockPayments;
  @Autowired MutableClockConfiguration.MutableClock clock;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @BeforeEach
  void resetClock() {
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
  }

  @Test
  void monthlyYearlyAndLifetimePurchasesGrantPremiumWithoutTouchingLegacyFlag() {
    UUID monthlyOwner = owner();
    var monthly =
        subscriptions.purchase(monthlyOwner, "m-" + monthlyOwner, SubscriptionPlan.MONTHLY);
    assertThat(monthly.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertPremium(monthlyOwner, SubscriptionPlan.MONTHLY);
    assertLegacyPremiumUnchanged(monthlyOwner);

    UUID yearlyOwner = owner();
    subscriptions.purchase(yearlyOwner, "y-" + yearlyOwner, SubscriptionPlan.YEARLY);
    assertPremium(yearlyOwner, SubscriptionPlan.YEARLY);

    UUID lifetimeOwner = owner();
    subscriptions.purchase(lifetimeOwner, "l-" + lifetimeOwner, SubscriptionPlan.LIFETIME);
    MembershipSnapshot lifetime = entitlements.resolve(lifetimeOwner);
    assertThat(lifetime.isPremium()).isTrue();
    assertThat(lifetime.plan()).isEqualTo(SubscriptionPlan.LIFETIME);
    assertThat(lifetime.validUntil()).isNull();
  }

  @Test
  void failedPurchaseDoesNotGrantPremiumAndDuplicateRequestDoesNotChargeTwice() {
    UUID ownerId = owner();
    var failed = subscriptions.failPurchase(ownerId, "fail-" + ownerId, SubscriptionPlan.MONTHLY);
    assertThat(failed.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    assertThat(occupyingCount(ownerId)).isZero();

    int charges = mockPayments.chargeCount();
    subscriptions.purchase(ownerId, "ok-" + ownerId, SubscriptionPlan.MONTHLY);
    subscriptions.purchase(ownerId, "ok-" + ownerId, SubscriptionPlan.MONTHLY);
    assertThat(mockPayments.chargeCount()).isEqualTo(charges + 1);
    assertThatThrownBy(
            () -> subscriptions.purchase(ownerId, "ok-" + ownerId, SubscriptionPlan.YEARLY))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.EVENT_PAYLOAD_CONFLICT);
  }

  @Test
  void renewalGraceCancellationPlanChangeAndLifetimeUpgradeFollowApprovedRules() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "life-" + ownerId, SubscriptionPlan.MONTHLY);
    SubscriptionEntity monthly = occupying(ownerId);
    Instant firstEnd = monthly.getExpiresAt();

    clock.setInstant(firstEnd);
    subscriptions.failRenewal(ownerId);
    SubscriptionEntity grace = occupying(ownerId);
    assertThat(grace.getStatus()).isEqualTo(SubscriptionStatus.GRACE_PERIOD);
    assertThat(grace.getGracePeriodUntil()).isEqualTo(firstEnd.plusSeconds(72 * 3600));
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();

    subscriptions.failRenewal(ownerId);
    assertThat(occupying(ownerId).getGracePeriodUntil()).isEqualTo(firstEnd.plusSeconds(72 * 3600));

    subscriptions.renew(ownerId);
    SubscriptionEntity renewed = occupying(ownerId);
    assertThat(renewed.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(renewed.getExpiresAt()).isAfter(firstEnd);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();

    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY);
    assertThat(occupying(ownerId).getPendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);
    subscriptions.cancelAutoRenewal(ownerId);
    SubscriptionEntity cancelled = occupying(ownerId);
    assertThat(cancelled.isAutoRenewEnabled()).isFalse();
    assertThat(cancelled.getPendingPlan()).isNull();
    subscriptions.cancelAutoRenewal(ownerId);
    subscriptions.restoreAutoRenewal(ownerId);
    assertThat(occupying(ownerId).isAutoRenewEnabled()).isTrue();

    subscriptions.purchase(ownerId, "up-" + ownerId, SubscriptionPlan.LIFETIME);
    SubscriptionEntity lifetime = occupying(ownerId);
    assertThat(lifetime.getPlan()).isEqualTo(SubscriptionPlan.LIFETIME);
    assertThat(lifetime.getReplacesSubscriptionId()).isEqualTo(renewed.getId());
    assertThat(subscriptionRows.findById(renewed.getId()).orElseThrow().getStatus())
        .isEqualTo(SubscriptionStatus.SUPERSEDED);
    assertThatThrownBy(
            () -> subscriptions.purchase(ownerId, "again-" + ownerId, SubscriptionPlan.MONTHLY))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  void lifetimeRefundRestoresEligibleRecurringGrantWithRenewalDisabled() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "rec-" + ownerId, SubscriptionPlan.YEARLY);
    SubscriptionEntity yearly = occupying(ownerId);
    Instant originalExpiry = yearly.getExpiresAt();
    subscriptions.purchase(ownerId, "life-" + ownerId, SubscriptionPlan.LIFETIME);
    String lifetimeTxn = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);

    var refunded = subscriptions.refundFull(ownerId, lifetimeTxn);
    assertThat(refunded.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    SubscriptionEntity restored = occupying(ownerId);
    assertThat(restored.getId()).isEqualTo(yearly.getId());
    assertThat(restored.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(restored.getExpiresAt()).isEqualTo(originalExpiry);
    assertThat(restored.isAutoRenewEnabled()).isFalse();
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();

    var replayed = subscriptions.refundFull(ownerId, lifetimeTxn);
    assertThat(replayed.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(occupying(ownerId).getId()).isEqualTo(yearly.getId());
    subscriptions.restoreAutoRenewal(ownerId);
    assertThat(occupying(ownerId).isAutoRenewEnabled()).isTrue();
  }

  @Test
  void directLifetimeRefundReplayDoesNotRequireAnOccupyingGrant() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "solo-" + ownerId, SubscriptionPlan.LIFETIME);
    String lifetimeTxn = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId);
    assertThat(subscriptions.refundFull(ownerId, lifetimeTxn).outcome())
        .isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    assertThat(subscriptions.refundFull(ownerId, lifetimeTxn).outcome())
        .isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThat(occupyingCount(ownerId)).isZero();
  }

  @Test
  void refundBeforeOriginalPaymentStaysUnresolvedUntilThePaymentExists() {
    UUID ownerId = owner();
    var missing =
        subscriptions.apply(
            ownerId,
            mockPayments.refundFull(
                "sub-missing-" + ownerId, "txn-missing-" + ownerId, clock.instant()));
    assertThat(missing.outcome()).isEqualTo(EventProcessingOutcome.UNRESOLVED);
    assertThat(historyCount(ownerId)).isZero();

    subscriptions.purchase(ownerId, "late-" + ownerId, SubscriptionPlan.MONTHLY);
    var refunded =
        subscriptions.refundFull(
            ownerId, SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId));
    assertThat(refunded.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
  }

  @Test
  void staleRenewalFailureDoesNotOverwriteANewerSuccessfulRenewal() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "ord-" + ownerId, SubscriptionPlan.MONTHLY);
    SubscriptionEntity first = occupying(ownerId);
    Instant firstEnd = first.getExpiresAt();
    clock.setInstant(firstEnd);
    subscriptions.renew(ownerId);
    SubscriptionEntity renewed = occupying(ownerId);
    Instant renewedEnd = renewed.getExpiresAt();

    var staleFailure =
        subscriptions.apply(
            ownerId,
            mockPayments.failRenewal(
                first.getProviderSubscriptionId(),
                SubscriptionPlan.MONTHLY,
                first.getStartedAt(),
                firstEnd,
                firstEnd));
    assertThat(staleFailure.outcome()).isEqualTo(EventProcessingOutcome.IGNORED);
    assertThat(occupying(ownerId).getExpiresAt()).isEqualTo(renewedEnd);
    assertThat(occupying(ownerId).getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
  }

  @Test
  void expiredPreviousGrantIsNotRestoredAfterLifetimeRefund() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "exp-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant originalExpiry = occupying(ownerId).getExpiresAt();
    subscriptions.purchase(ownerId, "life-exp-" + ownerId, SubscriptionPlan.LIFETIME);
    clock.setInstant(originalExpiry);
    subscriptions.refundFull(
        ownerId, SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId));
    assertThat(occupyingCount(ownerId)).isZero();
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
  }

  @Test
  void partialRefundKeepsAccessAndRevocationRemovesIt() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "p-" + ownerId, SubscriptionPlan.MONTHLY);
    subscriptions.refundPartial(
        ownerId,
        SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, ownerId),
        "partial-p",
        "1.0000");
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    subscriptions.revoke(ownerId);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    assertThat(occupyingCount(ownerId)).isZero();
  }

  @Test
  void staleActiveRowDoesNotBlockANewPurchase() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "old-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant expires = occupying(ownerId).getExpiresAt();
    clock.setInstant(expires);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
    subscriptions.purchase(ownerId, "new-" + ownerId, SubscriptionPlan.YEARLY);
    assertThat(occupying(ownerId).getPlan()).isEqualTo(SubscriptionPlan.YEARLY);
  }

  private UUID owner() {
    return SubscriptionPersistenceSupport.createAccount(transactions, accounts);
  }

  private SubscriptionEntity occupying(UUID ownerId) {
    return transactions.execute(
        status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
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

  private void assertPremium(UUID ownerId, SubscriptionPlan plan) {
    MembershipSnapshot snapshot = entitlements.resolve(ownerId);
    assertThat(snapshot.isPremium()).isTrue();
    assertThat(snapshot.plan()).isEqualTo(plan);
  }

  private int historyCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from subscription_transactions where owner_id = ?",
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private void assertLegacyPremiumUnchanged(UUID ownerId) {
    Integer premiumColumns =
        jdbc.queryForObject(
            """
            select count(*) from information_schema.columns
            where table_name = 'accounts' and column_name = 'premium'
            """,
            Integer.class);
    assertThat(premiumColumns).isZero();
    assertThat(ownerId).isNotNull();
  }
}
