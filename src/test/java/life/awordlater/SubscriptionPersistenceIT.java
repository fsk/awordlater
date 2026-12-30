package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionStatus;
import life.awordlater.subscription.repository.SubscriptionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class SubscriptionPersistenceIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionRepository subscriptions;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @Test
  void persistsMonthlyYearlyAndLifetimeSubscriptionsWithAuditAndVersion() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID yearlyOwner = SubscriptionPersistenceSupport.createAccount(transactions, accounts);

    UUID monthlyId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionPersistenceSupport.monthly(ownerId, "monthly-" + ownerId))
                    .getId());
    UUID yearlyId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionEntity.yearly(
                            yearlyOwner,
                            SubscriptionProvider.MOCK,
                            "yearly-" + yearlyOwner,
                            SubscriptionPersistenceSupport.START,
                            SubscriptionPersistenceSupport.YEAR_END))
                    .getId());

    SubscriptionEntity monthly = subscriptions.findById(monthlyId).orElseThrow();
    assertThat(monthly.getId()).isNotNull();
    assertThat(monthly.getCreatedAt()).isNotNull();
    assertThat(monthly.getUpdatedAt()).isNotNull();
    assertThat(monthly.getVersion()).isZero();
    assertThat(monthly.getPlan()).isEqualTo(SubscriptionPlan.MONTHLY);

    transactions.executeWithoutResult(
        status -> {
          SubscriptionEntity loaded = subscriptions.findById(monthlyId).orElseThrow();
          loaded.disableAutoRenewal(SubscriptionPersistenceSupport.START.plusSeconds(30));
        });
    SubscriptionEntity updated = subscriptions.findById(monthlyId).orElseThrow();
    assertThat(updated.getVersion()).isEqualTo(1L);
    assertThat(updated.isAutoRenewEnabled()).isFalse();
    assertThat(subscriptions.findById(yearlyId).orElseThrow().getPlan())
        .isEqualTo(SubscriptionPlan.YEARLY);

    UUID lifetimeOwner = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID lifetimeId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionEntity.lifetime(
                            lifetimeOwner,
                            SubscriptionProvider.MOCK,
                            "lifetime-" + lifetimeOwner,
                            SubscriptionPersistenceSupport.START))
                    .getId());
    SubscriptionEntity lifetime = subscriptions.findById(lifetimeId).orElseThrow();
    assertThat(lifetime.getExpiresAt()).isNull();
    assertThat(lifetime.isAutoRenewEnabled()).isFalse();
  }

  @Test
  void occupyingLookupDoesNotTreatStatusAloneAsEntitlement() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    transactions.executeWithoutResult(
        status ->
            subscriptions.saveAndFlush(
                SubscriptionPersistenceSupport.monthly(ownerId, "occ-" + ownerId)));

    List<SubscriptionEntity> occupying =
        subscriptions.findByOwnerIdAndStatusIn(
            ownerId, List.of(SubscriptionStatus.ACTIVE, SubscriptionStatus.GRACE_PERIOD));
    assertThat(occupying).hasSize(1);
    assertThat(occupying.getFirst().isExpiredAt(SubscriptionPersistenceSupport.MONTH_END)).isTrue();
  }

  @Test
  void staleUpdateFailsOptimisticLock() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionPersistenceSupport.monthly(ownerId, "lock-" + ownerId))
                    .getId());
    SubscriptionEntity stale = subscriptions.findById(subscriptionId).orElseThrow();
    transactions.executeWithoutResult(
        status ->
            subscriptions
                .findById(subscriptionId)
                .orElseThrow()
                .disableAutoRenewal(SubscriptionPersistenceSupport.START.plusSeconds(5)));

    stale.disableAutoRenewal(SubscriptionPersistenceSupport.START.plusSeconds(6));
    assertThatThrownBy(
            () -> transactions.executeWithoutResult(status -> subscriptions.saveAndFlush(stale)))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);
  }

  @Test
  void premiumBooleanRemainsPhysicallyPresentAndUnchanged() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    Boolean premium =
        jdbc.queryForObject("select premium from accounts where id = ?", Boolean.class, ownerId);
    Integer subscriptionCount =
        jdbc.queryForObject(
            "select count(*) from subscriptions where owner_id = ?", Integer.class, ownerId);
    Integer premiumColumns =
        jdbc.queryForObject(
            """
            select count(*) from information_schema.columns
            where table_name = 'accounts' and column_name = 'premium'
            """,
            Integer.class);
    assertThat(premium).isFalse();
    assertThat(subscriptionCount).isZero();
    assertThat(premiumColumns).isEqualTo(1);
  }

  @Test
  void missingAccountIsRejected() {
    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status ->
                        subscriptions.saveAndFlush(
                            SubscriptionPersistenceSupport.monthly(
                                UUID.randomUUID(), "missing-owner"))))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void historyOrderingIsDeterministic() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    Instant later = SubscriptionPersistenceSupport.START.plusSeconds(10);
    transactions.executeWithoutResult(
        status -> {
          subscriptions.saveAndFlush(
              SubscriptionEntity.monthly(
                  ownerId,
                  SubscriptionProvider.MOCK,
                  "hist-a-" + ownerId,
                  SubscriptionPersistenceSupport.START,
                  SubscriptionPersistenceSupport.MONTH_END));
        });
    UUID first =
        jdbc.queryForObject("select id from subscriptions where owner_id = ?", UUID.class, ownerId);
    transactions.executeWithoutResult(
        status -> {
          SubscriptionEntity existing = subscriptions.findById(first).orElseThrow();
          existing.expire(SubscriptionPersistenceSupport.MONTH_END);
          subscriptions.saveAndFlush(existing);
          subscriptions.saveAndFlush(
              SubscriptionEntity.yearly(
                  ownerId,
                  SubscriptionProvider.MOCK,
                  "hist-b-" + ownerId,
                  later,
                  later.plusSeconds(86400)));
        });

    assertThat(subscriptions.findByOwnerIdOrderByStartedAtDescIdDesc(ownerId))
        .extracting(SubscriptionEntity::getPlan)
        .containsExactly(SubscriptionPlan.YEARLY, SubscriptionPlan.MONTHLY);
  }
}
