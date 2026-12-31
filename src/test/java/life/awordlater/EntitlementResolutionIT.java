package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.Feature;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.service.EntitlementService;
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
@Import(EntitlementClockConfiguration.class)
class EntitlementResolutionIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionRepository subscriptions;
  @Autowired EntitlementService entitlements;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @Test
  void resolvesFreeWithoutSubscriptionsAndIgnoresLegacyPremiumFlag() {
    UUID ownerId = createAccount(true);
    MembershipSnapshot snapshot = entitlements.resolve(ownerId);
    assertThat(snapshot.isPremium()).isFalse();
    assertThat(snapshot.plan()).isNull();
    assertThat(snapshot.hasFeature(Feature.OFFLINE_STUDY)).isFalse();
    assertThat(snapshot.limits().dailyWordAdditions().finiteValue()).isEqualTo(10);
  }

  @Test
  void resolvesMonthlyYearlyLifetimeAndCancelledRenewal() {
    UUID monthlyOwner = createAccount(false);
    persist(
        SubscriptionEntity.monthly(
            monthlyOwner,
            SubscriptionProvider.MOCK,
            "m-" + monthlyOwner,
            SubscriptionPersistenceSupport.START,
            SubscriptionPersistenceSupport.MONTH_END));
    MembershipSnapshot monthly = entitlements.resolve(monthlyOwner);
    assertThat(monthly.isPremium()).isTrue();
    assertThat(monthly.plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(monthly.validUntil()).isEqualTo(SubscriptionPersistenceSupport.MONTH_END);
    assertThat(monthly.hasFeature(Feature.AI_WORD_COMPLETION)).isTrue();
    assertThat(monthly.limits().dailyWordAdditions().isUnlimited()).isTrue();

    UUID yearlyOwner = createAccount(false);
    persist(
        SubscriptionEntity.yearly(
            yearlyOwner,
            SubscriptionProvider.MOCK,
            "y-" + yearlyOwner,
            SubscriptionPersistenceSupport.START,
            SubscriptionPersistenceSupport.YEAR_END));
    assertThat(entitlements.resolve(yearlyOwner).plan()).isEqualTo(SubscriptionPlan.YEARLY);

    UUID lifetimeOwner = createAccount(false);
    persist(
        SubscriptionEntity.lifetime(
            lifetimeOwner,
            SubscriptionProvider.MOCK,
            "l-" + lifetimeOwner,
            SubscriptionPersistenceSupport.START));
    MembershipSnapshot lifetime = entitlements.resolve(lifetimeOwner);
    assertThat(lifetime.isPremium()).isTrue();
    assertThat(lifetime.plan()).isEqualTo(SubscriptionPlan.LIFETIME);
    assertThat(lifetime.validUntil()).isNull();

    UUID cancelledOwner = createAccount(false);
    UUID cancelledId =
        persist(
            SubscriptionEntity.monthly(
                cancelledOwner,
                SubscriptionProvider.MOCK,
                "c-" + cancelledOwner,
                SubscriptionPersistenceSupport.START,
                SubscriptionPersistenceSupport.MONTH_END));
    transactions.executeWithoutResult(
        status ->
            subscriptions
                .findById(cancelledId)
                .orElseThrow()
                .disableAutoRenewal(EntitlementClockConfiguration.NOW));
    assertThat(entitlements.resolve(cancelledOwner).isPremium()).isTrue();
  }

  @Test
  void deniesPendingTerminalExpiredAndFutureGrants() {
    UUID pendingOwner = createAccount(false);
    SubscriptionPersistenceSupport.insertMonthly(
        jdbc, pendingOwner, "PENDING", "p-" + pendingOwner);
    assertThat(entitlements.resolve(pendingOwner).isPremium()).isFalse();

    UUID expiredOwner = createAccount(false);
    persist(
        SubscriptionEntity.monthly(
            expiredOwner,
            SubscriptionProvider.MOCK,
            "e-" + expiredOwner,
            Instant.parse("2025-12-01T12:00:00Z"),
            Instant.parse("2026-01-01T12:00:00Z")));
    assertThat(entitlements.resolve(expiredOwner).isPremium()).isFalse();

    UUID futureOwner = createAccount(false);
    persist(
        SubscriptionEntity.monthly(
            futureOwner,
            SubscriptionProvider.MOCK,
            "f-" + futureOwner,
            Instant.parse("2026-02-01T12:00:00Z"),
            Instant.parse("2026-03-01T12:00:00Z")));
    assertThat(entitlements.resolve(futureOwner).isPremium()).isFalse();

    UUID refundedOwner = createAccount(false);
    UUID refundedId =
        persist(
            SubscriptionEntity.monthly(
                refundedOwner,
                SubscriptionProvider.MOCK,
                "r-" + refundedOwner,
                SubscriptionPersistenceSupport.START,
                SubscriptionPersistenceSupport.MONTH_END));
    transactions.executeWithoutResult(
        status ->
            subscriptions
                .findById(refundedId)
                .orElseThrow()
                .refund(EntitlementClockConfiguration.NOW));
    assertThat(entitlements.resolve(refundedOwner).isPremium()).isFalse();

    UUID revokedOwner = createAccount(false);
    UUID revokedId =
        persist(
            SubscriptionEntity.lifetime(
                revokedOwner,
                SubscriptionProvider.MOCK,
                "v-" + revokedOwner,
                SubscriptionPersistenceSupport.START));
    transactions.executeWithoutResult(
        status ->
            subscriptions
                .findById(revokedId)
                .orElseThrow()
                .revoke(EntitlementClockConfiguration.NOW));
    assertThat(entitlements.resolve(revokedOwner).isPremium()).isFalse();

    UUID supersededOwner = createAccount(false);
    UUID supersededId =
        persist(
            SubscriptionEntity.monthly(
                supersededOwner,
                SubscriptionProvider.MOCK,
                "s-" + supersededOwner,
                SubscriptionPersistenceSupport.START,
                SubscriptionPersistenceSupport.MONTH_END));
    transactions.executeWithoutResult(
        status -> subscriptions.findById(supersededId).orElseThrow().markSuperseded());
    persist(
        SubscriptionEntity.lifetime(
            supersededOwner,
            SubscriptionProvider.MOCK,
            "sl-" + supersededOwner,
            EntitlementClockConfiguration.NOW));
    assertThat(entitlements.resolve(supersededOwner).plan()).isEqualTo(SubscriptionPlan.LIFETIME);
  }

  @Test
  void gracePeriodHonorsExclusiveDeadlineAndHistoricalRowsDoNotGrant() {
    UUID graceOwner = createAccount(false);
    UUID graceId =
        persist(
            SubscriptionEntity.monthly(
                graceOwner,
                SubscriptionProvider.MOCK,
                "g-" + graceOwner,
                SubscriptionPersistenceSupport.START,
                Instant.parse("2026-01-10T12:00:00Z")));
    transactions.executeWithoutResult(
        status ->
            subscriptions
                .findById(graceId)
                .orElseThrow()
                .enterGracePeriod(Instant.parse("2026-01-20T12:00:00Z")));
    MembershipSnapshot grace = entitlements.resolve(graceOwner);
    assertThat(grace.isPremium()).isTrue();
    assertThat(grace.validUntil()).isEqualTo(Instant.parse("2026-01-20T12:00:00Z"));

    UUID expiredGraceOwner = createAccount(false);
    UUID expiredGraceId =
        persist(
            SubscriptionEntity.monthly(
                expiredGraceOwner,
                SubscriptionProvider.MOCK,
                "eg-" + expiredGraceOwner,
                SubscriptionPersistenceSupport.START,
                Instant.parse("2026-01-05T12:00:00Z")));
    transactions.executeWithoutResult(
        status ->
            subscriptions
                .findById(expiredGraceId)
                .orElseThrow()
                .enterGracePeriod(Instant.parse("2026-01-10T12:00:00Z")));
    assertThat(entitlements.resolve(expiredGraceOwner).isPremium()).isFalse();

    UUID historyOwner = createAccount(false);
    SubscriptionPersistenceSupport.insertMonthly(
        jdbc, historyOwner, "EXPIRED", "hx-" + historyOwner);
    persist(
        SubscriptionEntity.monthly(
            historyOwner,
            SubscriptionProvider.MOCK,
            "hn-" + historyOwner,
            SubscriptionPersistenceSupport.START,
            SubscriptionPersistenceSupport.MONTH_END));
    assertThat(entitlements.resolve(historyOwner).isPremium()).isTrue();
  }

  @Test
  void validSubscriptionGrantsPremiumWhenLegacyFlagIsFalse() {
    UUID ownerId = createAccount(false);
    persist(
        SubscriptionEntity.monthly(
            ownerId,
            SubscriptionProvider.MOCK,
            "legacy-" + ownerId,
            SubscriptionPersistenceSupport.START,
            SubscriptionPersistenceSupport.MONTH_END));
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
  }

  @Test
  void unknownOwnerWithoutOccupyingGrantResolvesFreeWithoutAuthenticating() {
    assertThat(entitlements.resolve(UUID.randomUUID()).isPremium()).isFalse();
  }

  private UUID createAccount(boolean premium) {
    return transactions.execute(
        status ->
            accounts
                .save(
                    AccountEntity.builder()
                        .email(UUID.randomUUID() + "@example.org")
                        .passwordHash("hash")
                        .timeZone("UTC")
                        .premium(premium)
                        .build())
                .getId());
  }

  private UUID persist(SubscriptionEntity entity) {
    UUID id = transactions.execute(status -> subscriptions.saveAndFlush(entity).getId());
    SubscriptionPersistenceSupport.insertPaidCoverage(
        jdbc,
        entity.getOwnerId(),
        id,
        entity.getPlan(),
        entity.getStartedAt(),
        entity.getExpiresAt());
    return id;
  }
}
