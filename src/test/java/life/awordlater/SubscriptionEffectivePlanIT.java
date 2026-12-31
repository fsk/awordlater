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
import life.awordlater.subscription.model.SubscriptionPlan;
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
class SubscriptionEffectivePlanIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionService subscriptions;
  @Autowired SubscriptionRepository subscriptionRows;
  @Autowired EntitlementService entitlements;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired MutableClockConfiguration.MutableClock clock;

  @BeforeEach
  void resetClock() {
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
  }

  @Test
  void monthlyToYearlyEarlyPaidTransitionAllowsALaterMonthlySelection() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "my-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant monthlyEnd = occupying(ownerId).getExpiresAt();
    Instant yearlyPaidAt = monthlyEnd.minusSeconds(2 * 24 * 60 * 60);
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY);
    clock.setInstant(yearlyPaidAt);
    subscriptions.renew(ownerId);
    Instant yearlyEnd = occupying(ownerId).getExpiresAt();
    assertThat(occupying(ownerId).getPlan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(occupying(ownerId).isPendingPlanConfirmed()).isTrue();

    clock.setInstant(monthlyEnd.minusSeconds(60));
    assertThatThrownBy(() -> subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.MONTHLY))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
    assertThat(subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY).outcome())
        .isEqualTo(EventProcessingOutcome.REPLAYED);

    clock.setInstant(monthlyEnd);
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.YEARLY);
    assertThat(subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.MONTHLY).outcome())
        .isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(occupying(ownerId).getPendingPlan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(occupying(ownerId).getExpiresAt()).isEqualTo(yearlyEnd);
    clock.setInstant(monthlyEnd.plusSeconds(60));
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.YEARLY);

    clock.setInstant(yearlyEnd.minusSeconds(60));
    assertThat(subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.MONTHLY).outcome())
        .isEqualTo(EventProcessingOutcome.REPLAYED);
    assertThatThrownBy(() -> subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
  }

  @Test
  void yearlyToMonthlyEarlyPaidTransitionAllowsALaterYearlySelection() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "ym-" + ownerId, SubscriptionPlan.YEARLY);
    Instant yearlyEnd = occupying(ownerId).getExpiresAt();
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.MONTHLY);
    clock.setInstant(yearlyEnd.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    clock.setInstant(yearlyEnd);
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY).outcome())
        .isEqualTo(EventProcessingOutcome.APPLIED);
    assertThat(occupying(ownerId).getPendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);
  }

  @Test
  void paidTransitionSurvivesCancellationReloadAndFutureRefund() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "cx-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant monthlyEnd = occupying(ownerId).getExpiresAt();
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY);
    clock.setInstant(monthlyEnd.minusSeconds(2 * 24 * 60 * 60));
    subscriptions.renew(ownerId);
    String yearlyPayment = latestRenewal(ownerId);
    subscriptions.cancelAutoRenewal(ownerId);
    assertThat(occupying(ownerId).isPendingPlanConfirmed()).isTrue();
    assertThat(occupying(ownerId).getPendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);

    SubscriptionEntity reloaded =
        transactions.execute(
            status -> subscriptionRows.findOccupyingByOwnerId(ownerId).orElseThrow());
    assertThat(reloaded.effectivePlanAt(monthlyEnd)).isEqualTo(SubscriptionPlan.YEARLY);

    subscriptions.refundFull(ownerId, yearlyPayment);
    clock.setInstant(monthlyEnd.minusSeconds(60));
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    clock.setInstant(monthlyEnd);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
  }

  @Test
  void sequentialApprovedPlanChangesFollowEffectiveBoundaries() {
    UUID ownerId = owner();
    subscriptions.purchase(ownerId, "seq-" + ownerId, SubscriptionPlan.MONTHLY);
    Instant monthlyEnd = occupying(ownerId).getExpiresAt();
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.YEARLY);
    clock.setInstant(monthlyEnd);
    subscriptions.renew(ownerId);
    Instant yearlyEnd = occupying(ownerId).getExpiresAt();
    clock.setInstant(monthlyEnd.plusSeconds(60));
    subscriptions.schedulePlanChange(ownerId, SubscriptionPlan.MONTHLY);
    clock.setInstant(yearlyEnd);
    subscriptions.renew(ownerId);
    clock.setInstant(yearlyEnd.plusSeconds(60));
    assertThat(entitlements.resolve(ownerId).plan()).isEqualTo(SubscriptionPlan.MONTHLY);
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
}
