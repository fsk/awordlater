package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.entity.SubscriptionPurchaseRequestEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.provider.MockPaymentProvider;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionPurchaseRequestService;
import life.awordlater.subscription.service.SubscriptionService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class SubscriptionRestartRecoveryIT {

  private static final Instant START = Instant.parse("2026-01-15T12:00:00Z");

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void restartAfterUnclaimedReservationCompletesWithoutASecondLogicalCharge() {
    UUID ownerId;
    String requestId;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      requestId = "unc-" + ownerId;
      first
          .getBean(SubscriptionPurchaseRequestService.class)
          .reserve(new PurchaseRequest(ownerId, requestId, SubscriptionPlan.MONTHLY));
    }
    try (ConfigurableApplicationContext second = start()) {
      var recovered =
          second
              .getBean(SubscriptionService.class)
              .purchase(ownerId, requestId, SubscriptionPlan.MONTHLY);
      assertThat(recovered.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
      assertThat(paymentCount(second, ownerId)).isEqualTo(1);
      assertThat(subscriptionCount(second, ownerId)).isEqualTo(1);
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isTrue();
      assertThat(second.getBean(MockPaymentProvider.class).chargeCount()).isEqualTo(1);
    }
  }

  @Test
  void restartAfterClaimedUnknownPurchaseDoesNotAuthorizeAnotherCharge() {
    UUID ownerId;
    String requestId;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      requestId = "clm-" + ownerId;
      var requests = first.getBean(SubscriptionPurchaseRequestService.class);
      SubscriptionPurchaseRequestEntity reserved =
          requests.reserve(new PurchaseRequest(ownerId, requestId, SubscriptionPlan.MONTHLY));
      requests.claim(ownerId, requestId, reserved.getAttemptId());
    }
    try (ConfigurableApplicationContext second = start()) {
      int invocations = second.getBean(MockPaymentProvider.class).purchaseInvocations();
      assertThatThrownBy(
              () -> second.getBean(SubscriptionService.class).recoverPurchase(ownerId, requestId))
          .isInstanceOf(BusinessException.class)
          .extracting(exception -> ((BusinessException) exception).errorCode())
          .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
      assertThat(second.getBean(MockPaymentProvider.class).purchaseInvocations())
          .isEqualTo(invocations);
      assertThat(paymentCount(second, ownerId)).isZero();
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isFalse();
    }
  }

  @Test
  void restartAfterInMemoryProviderChargeWithoutPersistenceDoesNotAuthorizeAnotherCharge() {
    UUID ownerId;
    String requestId;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      requestId = "mem-" + ownerId;
      var requests = first.getBean(SubscriptionPurchaseRequestService.class);
      var provider = first.getBean(MockPaymentProvider.class);
      SubscriptionPurchaseRequestEntity reserved =
          requests.reserve(new PurchaseRequest(ownerId, requestId, SubscriptionPlan.MONTHLY));
      requests.claim(ownerId, requestId, reserved.getAttemptId());
      provider.purchase(
          new PurchaseRequest(ownerId, requestId, SubscriptionPlan.MONTHLY),
          reserved.getId(),
          reserved.getReservedAt());
      assertThat(provider.chargeCount()).isEqualTo(1);
    }
    try (ConfigurableApplicationContext second = start()) {
      int invocations = second.getBean(MockPaymentProvider.class).purchaseInvocations();
      assertThatThrownBy(
              () -> second.getBean(SubscriptionService.class).recoverPurchase(ownerId, requestId))
          .isInstanceOf(BusinessException.class)
          .extracting(exception -> ((BusinessException) exception).errorCode())
          .isEqualTo(ErrorCode.SUBSCRIPTION_CONFLICT);
      assertThat(second.getBean(MockPaymentProvider.class).purchaseInvocations())
          .isEqualTo(invocations);
      assertThat(second.getBean(MockPaymentProvider.class).chargeCount()).isZero();
      assertThat(paymentCount(second, ownerId)).isZero();
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isFalse();
    }
  }

  @Test
  void restartAfterConfirmedChargeFinalizesWithoutASecondCharge() {
    UUID ownerId;
    String requestId;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      requestId = "chg-" + ownerId;
      var requests = first.getBean(SubscriptionPurchaseRequestService.class);
      var provider = first.getBean(MockPaymentProvider.class);
      SubscriptionPurchaseRequestEntity reserved =
          requests.reserve(new PurchaseRequest(ownerId, requestId, SubscriptionPlan.MONTHLY));
      requests.claim(ownerId, requestId, reserved.getAttemptId());
      var event =
          provider.purchase(
              new PurchaseRequest(ownerId, requestId, SubscriptionPlan.MONTHLY),
              reserved.getId(),
              reserved.getReservedAt());
      requests.markCharged(ownerId, requestId, reserved.getAttemptId(), event);
    }
    try (ConfigurableApplicationContext second = start()) {
      var recovered = second.getBean(SubscriptionService.class).recoverPurchase(ownerId, requestId);
      assertThat(recovered.outcome())
          .isIn(EventProcessingOutcome.APPLIED, EventProcessingOutcome.REPLAYED);
      assertThat(paymentCount(second, ownerId)).isEqualTo(1);
      assertThat(subscriptionCount(second, ownerId)).isEqualTo(1);
      assertThat(second.getBean(MockPaymentProvider.class).chargeCount()).isZero();
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isTrue();
    }
  }

  @Test
  void restartAfterSuccessfulPurchaseKeepsCoverageAndReplayIdentity() {
    UUID ownerId;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      first
          .getBean(SubscriptionService.class)
          .purchase(ownerId, "ok-" + ownerId, SubscriptionPlan.MONTHLY);
    }
    try (ConfigurableApplicationContext second = start()) {
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isTrue();
      assertThat(paymentCount(second, ownerId)).isEqualTo(1);
      var replay =
          second
              .getBean(SubscriptionService.class)
              .purchase(ownerId, "ok-" + ownerId, SubscriptionPlan.MONTHLY);
      assertThat(replay.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
      assertThat(paymentCount(second, ownerId)).isEqualTo(1);
      assertThat(second.getBean(MockPaymentProvider.class).chargeCount()).isZero();
    }
  }

  @Test
  void restartAfterPartialRefundKeepsRemainingCoverageAndAccounting() {
    UUID ownerId;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      var subscriptions = first.getBean(SubscriptionService.class);
      subscriptions.purchase(ownerId, "part-" + ownerId, SubscriptionPlan.MONTHLY);
      subscriptions.refundPartial(
          ownerId, purchaseTransactionId(first, ownerId), "part-" + ownerId, "1.0000");
    }
    try (ConfigurableApplicationContext second = start()) {
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isTrue();
      assertThat(paymentCount(second, ownerId)).isEqualTo(1);
      assertThat(refundCount(second, ownerId)).isEqualTo(1);
    }
  }

  @Test
  void restartFollowedByReplayOfTheCapturedRenewalCommandDoesNotBuyTheNextPeriod() {
    UUID ownerId;
    life.awordlater.subscription.model.RenewalCommand command;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      var subscriptions = first.getBean(SubscriptionService.class);
      subscriptions.purchase(ownerId, "cmd-" + ownerId, SubscriptionPlan.MONTHLY);
      Instant expiry = occupyingExpiry(first, ownerId);
      clock(first).setInstant(expiry);
      command = subscriptions.captureRenewal(ownerId);
      subscriptions.renew(command);
      assertThat(paymentCount(first, ownerId)).isEqualTo(2);
    }
    try (ConfigurableApplicationContext second = start()) {
      clock(second).setInstant(command.expectedPeriodEnd());
      var replay = second.getBean(SubscriptionService.class).renew(command);
      assertThat(replay.outcome()).isEqualTo(EventProcessingOutcome.REPLAYED);
      assertThat(paymentCount(second, ownerId)).isEqualTo(2);
    }
  }

  @Test
  void restartAfterEarlyRenewalKeepsThePurchasedFuturePeriod() {
    UUID ownerId;
    Instant februaryStart;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      var subscriptions = first.getBean(SubscriptionService.class);
      subscriptions.purchase(ownerId, "early-" + ownerId, SubscriptionPlan.MONTHLY);
      februaryStart = occupyingExpiry(first, ownerId);
      clock(first).setInstant(februaryStart.minusSeconds(2 * 24 * 60 * 60));
      subscriptions.renew(ownerId);
    }
    try (ConfigurableApplicationContext second = start()) {
      clock(second).setInstant(februaryStart.minusSeconds(60));
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isTrue();
      clock(second).setInstant(februaryStart.plusSeconds(60));
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isTrue();
      assertThat(paymentCount(second, ownerId)).isEqualTo(2);
      assertThat(subscriptionCount(second, ownerId)).isEqualTo(1);
    }
  }

  @Test
  void restartAfterLifetimeActivationKeepsLifetimePremium() {
    UUID ownerId;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      first
          .getBean(SubscriptionService.class)
          .purchase(ownerId, "life-" + ownerId, SubscriptionPlan.LIFETIME);
    }
    try (ConfigurableApplicationContext second = start()) {
      var snapshot = second.getBean(EntitlementService.class).resolve(ownerId);
      assertThat(snapshot.isPremium()).isTrue();
      assertThat(snapshot.plan()).isEqualTo(SubscriptionPlan.LIFETIME);
      assertThat(paymentCount(second, ownerId)).isEqualTo(1);
    }
  }

  @Test
  void restartDuringEligibleGraceKeepsPremiumUntilGraceEnds() {
    UUID ownerId;
    Instant expiresAt;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      var subscriptions = first.getBean(SubscriptionService.class);
      subscriptions.purchase(ownerId, "gr-" + ownerId, SubscriptionPlan.MONTHLY);
      expiresAt = occupyingExpiry(first, ownerId);
      clock(first).setInstant(expiresAt);
      subscriptions.failRenewal(ownerId);
      assertThat(first.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isTrue();
    }
    try (ConfigurableApplicationContext second = start()) {
      clock(second).setInstant(expiresAt.plusSeconds(60));
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isTrue();
      clock(second).setInstant(expiresAt.plusSeconds(72 * 60 * 60));
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isFalse();
      assertThat(paymentCount(second, ownerId)).isEqualTo(1);
    }
  }

  @Test
  void restartAfterRefundedPeriodAllowsADistinctRepurchase() {
    UUID ownerId;
    Instant februaryStart;
    String refundedFebruary;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      var subscriptions = first.getBean(SubscriptionService.class);
      subscriptions.purchase(ownerId, "rp-" + ownerId, SubscriptionPlan.MONTHLY);
      februaryStart = occupyingExpiry(first, ownerId);
      clock(first).setInstant(februaryStart.minusSeconds(2 * 24 * 60 * 60));
      subscriptions.renew(ownerId);
      refundedFebruary = latestRenewal(first, ownerId);
      subscriptions.refundFull(ownerId, refundedFebruary);
    }
    try (ConfigurableApplicationContext second = start()) {
      clock(second).setInstant(februaryStart);
      var repurchase = second.getBean(SubscriptionService.class).renew(ownerId);
      String purchasedFebruary = latestRenewal(second, ownerId);
      assertThat(repurchase.outcome()).isEqualTo(EventProcessingOutcome.APPLIED);
      assertThat(purchasedFebruary).isNotEqualTo(refundedFebruary);
      assertThat(paymentCount(second, ownerId)).isEqualTo(3);
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isTrue();
    }
  }

  @Test
  void restartAfterFullRefundDoesNotRestorePremium() {
    UUID ownerId;
    try (ConfigurableApplicationContext first = start()) {
      ownerId = createAccount(first);
      var subscriptions = first.getBean(SubscriptionService.class);
      subscriptions.purchase(ownerId, "rf-" + ownerId, SubscriptionPlan.MONTHLY);
      subscriptions.refundFull(ownerId, purchaseTransactionId(first, ownerId));
    }
    try (ConfigurableApplicationContext second = start()) {
      assertThat(second.getBean(EntitlementService.class).resolve(ownerId).isPremium()).isFalse();
      assertThat(refundCount(second, ownerId)).isEqualTo(1);
      assertThat(paymentCount(second, ownerId)).isEqualTo(1);
    }
  }

  private ConfigurableApplicationContext start() {
    ConfigurableApplicationContext context =
        new SpringApplicationBuilder(AwordlaterApplication.class, MutableClockConfiguration.class)
            .run(
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.profiles.active=test",
                "--awordlater.payment.mock.enabled=true",
                "--server.port=0");
    clock(context).setInstant(START);
    return context;
  }

  private MutableClockConfiguration.MutableClock clock(ConfigurableApplicationContext context) {
    return context.getBean(MutableClockConfiguration.MutableClock.class);
  }

  private Instant occupyingExpiry(ConfigurableApplicationContext context, UUID ownerId) {
    return context
        .getBean(JdbcTemplate.class)
        .queryForObject(
            """
            select expires_at from subscriptions
            where owner_id = ? and status in ('ACTIVE', 'GRACE_PERIOD')
            """,
            (rs, row) -> rs.getTimestamp("expires_at").toInstant(),
            ownerId);
  }

  private String latestRenewal(ConfigurableApplicationContext context, UUID ownerId) {
    return context
        .getBean(JdbcTemplate.class)
        .queryForObject(
            """
            select provider_transaction_id from subscription_transactions
            where owner_id = ? and event_type = 'RENEWAL_SUCCEEDED' and status = 'APPLIED'
            order by recorded_at desc, id desc
            limit 1
            """,
            String.class,
            ownerId);
  }

  private UUID createAccount(ConfigurableApplicationContext context) {
    return context
        .getBean(TransactionTemplate.class)
        .execute(
            status ->
                context
                    .getBean(AccountRepository.class)
                    .save(
                        AccountEntity.builder()
                            .email(UUID.randomUUID() + "@example.org")
                            .passwordHash("hash")
                            .timeZone("UTC")
                            .build())
                    .getId());
  }

  private int paymentCount(ConfigurableApplicationContext context, UUID ownerId) {
    Integer count =
        context
            .getBean(JdbcTemplate.class)
            .queryForObject(
                """
                select count(*) from subscription_transactions
                where owner_id = ? and status = 'APPLIED'
                  and event_type in ('PURCHASE_SUCCEEDED', 'RENEWAL_SUCCEEDED', 'LIFETIME_ACTIVATED')
                """,
                Integer.class,
                ownerId);
    return count == null ? 0 : count;
  }

  private int refundCount(ConfigurableApplicationContext context, UUID ownerId) {
    Integer count =
        context
            .getBean(JdbcTemplate.class)
            .queryForObject(
                """
                select count(*) from subscription_transactions
                where owner_id = ? and status = 'APPLIED'
                  and event_type in ('REFUND_FULL', 'REFUND_PARTIAL')
                """,
                Integer.class,
                ownerId);
    return count == null ? 0 : count;
  }

  private int subscriptionCount(ConfigurableApplicationContext context, UUID ownerId) {
    Integer count =
        context
            .getBean(JdbcTemplate.class)
            .queryForObject(
                "select count(*) from subscriptions where owner_id = ?", Integer.class, ownerId);
    return count == null ? 0 : count;
  }

  private String purchaseTransactionId(ConfigurableApplicationContext context, UUID ownerId) {
    return context
        .getBean(JdbcTemplate.class)
        .queryForObject(
            """
            select provider_transaction_id from subscription_transactions
            where owner_id = ? and event_type in ('PURCHASE_SUCCEEDED', 'LIFETIME_ACTIVATED')
              and status = 'APPLIED'
            """,
            String.class,
            ownerId);
  }
}
