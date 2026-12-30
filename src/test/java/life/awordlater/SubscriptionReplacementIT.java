package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionStatus;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.repository.SubscriptionTransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class SubscriptionReplacementIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionRepository subscriptions;
  @Autowired SubscriptionTransactionRepository history;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @Test
  void monthlyToLifetimeReplacementPreservesHistoryAndRequiresFlush() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID monthlyId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionPersistenceSupport.monthly(ownerId, "rep-m-" + ownerId))
                    .getId());

    transactions.executeWithoutResult(
        status -> {
          SubscriptionEntity monthly = subscriptions.findById(monthlyId).orElseThrow();
          monthly.markSuperseded();
          subscriptions.saveAndFlush(monthly);
          SubscriptionEntity lifetime =
              subscriptions.saveAndFlush(
                  SubscriptionEntity.lifetime(
                      ownerId,
                      SubscriptionProvider.MOCK,
                      "rep-l-" + ownerId,
                      SubscriptionPersistenceSupport.START.plusSeconds(10)));
          history.save(
              SubscriptionPersistenceSupport.purchaseHistory(
                  ownerId,
                  lifetime.getId(),
                  "life-" + ownerId,
                  SubscriptionPersistenceSupport.START.plusSeconds(10)));
        });

    SubscriptionEntity monthly = subscriptions.findById(monthlyId).orElseThrow();
    assertThat(monthly.getStatus()).isEqualTo(SubscriptionStatus.SUPERSEDED);
    assertThat(monthly.getStartedAt()).isEqualTo(SubscriptionPersistenceSupport.START);
    assertThat(monthly.getExpiresAt()).isEqualTo(SubscriptionPersistenceSupport.MONTH_END);
    assertThat(monthly.isAutoRenewEnabled()).isFalse();
    assertThat(
            subscriptions.findByOwnerIdAndStatusIn(
                ownerId, java.util.List.of(SubscriptionStatus.ACTIVE)))
        .singleElement()
        .extracting(SubscriptionEntity::getPlan)
        .isEqualTo(SubscriptionPlan.LIFETIME);
  }

  @Test
  void hibernateRequiresFlushBeforeReplacementInsert() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID monthlyId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionPersistenceSupport.monthly(ownerId, "flush-" + ownerId))
                    .getId());

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status -> {
                      SubscriptionEntity monthly = subscriptions.findById(monthlyId).orElseThrow();
                      monthly.markSuperseded();
                      subscriptions.save(monthly);
                      subscriptions.saveAndFlush(
                          SubscriptionEntity.lifetime(
                              ownerId,
                              SubscriptionProvider.MOCK,
                              "flush-life-" + ownerId,
                              SubscriptionPersistenceSupport.START.plusSeconds(4)));
                    }))
        .isInstanceOf(DataIntegrityViolationException.class);

    assertThat(subscriptions.findById(monthlyId).orElseThrow().getStatus())
        .isEqualTo(SubscriptionStatus.ACTIVE);
  }

  @Test
  void yearlyAndGracePeriodSubscriptionsCanBeSupersededByLifetime() {
    UUID yearlyOwner = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID yearlyId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionEntity.yearly(
                            yearlyOwner,
                            SubscriptionProvider.MOCK,
                            "rep-y-" + yearlyOwner,
                            SubscriptionPersistenceSupport.START,
                            SubscriptionPersistenceSupport.YEAR_END))
                    .getId());
    replaceWithLifetime(yearlyOwner, yearlyId, "life-y-" + yearlyOwner);

    UUID graceOwner = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID graceId =
        transactions.execute(
            status -> {
              SubscriptionEntity monthly =
                  subscriptions.saveAndFlush(
                      SubscriptionPersistenceSupport.monthly(graceOwner, "rep-g-" + graceOwner));
              monthly.enterGracePeriod(SubscriptionPersistenceSupport.GRACE_END);
              return monthly.getId();
            });
    replaceWithLifetime(graceOwner, graceId, "life-g-" + graceOwner);

    assertThat(subscriptions.findById(yearlyId).orElseThrow().getStatus())
        .isEqualTo(SubscriptionStatus.SUPERSEDED);
    assertThat(subscriptions.findById(graceId).orElseThrow().getGracePeriodUntil())
        .isEqualTo(SubscriptionPersistenceSupport.GRACE_END);
  }

  @Test
  void failedLifetimeInsertRollsBackSupersede() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID monthlyId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionPersistenceSupport.monthly(ownerId, "rb-m-" + ownerId))
                    .getId());

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status -> {
                      SubscriptionEntity monthly = subscriptions.findById(monthlyId).orElseThrow();
                      monthly.markSuperseded();
                      subscriptions.saveAndFlush(monthly);
                      subscriptions.saveAndFlush(
                          SubscriptionEntity.lifetime(
                              ownerId,
                              SubscriptionProvider.MOCK,
                              "rb-m-" + ownerId,
                              SubscriptionPersistenceSupport.START.plusSeconds(3)));
                    }))
        .isInstanceOf(DataIntegrityViolationException.class);

    SubscriptionEntity restored = subscriptions.findById(monthlyId).orElseThrow();
    assertThat(restored.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(restored.isAutoRenewEnabled()).isTrue();
    Integer lifetimeCount =
        jdbc.queryForObject(
            "select count(*) from subscriptions where owner_id = ? and plan = 'LIFETIME'",
            Integer.class,
            ownerId);
    assertThat(lifetimeCount).isZero();
  }

  @Test
  void expiredActiveReconciliationReleasesSlotAndKeepsHistory() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID expiredId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(SubscriptionPersistenceSupport.monthly(ownerId, "exp-" + ownerId))
                    .getId());

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status ->
                        subscriptions.saveAndFlush(
                            SubscriptionEntity.monthly(
                                ownerId,
                                SubscriptionProvider.MOCK,
                                "new-" + ownerId,
                                SubscriptionPersistenceSupport.MONTH_END,
                                SubscriptionPersistenceSupport.MONTH_END.plusSeconds(86400)))))
        .isInstanceOf(DataIntegrityViolationException.class);

    transactions.executeWithoutResult(
        status -> {
          SubscriptionEntity expired = subscriptions.findById(expiredId).orElseThrow();
          expired.expire(SubscriptionPersistenceSupport.MONTH_END);
          subscriptions.saveAndFlush(expired);
          subscriptions.saveAndFlush(
              SubscriptionEntity.monthly(
                  ownerId,
                  SubscriptionProvider.MOCK,
                  "new-" + ownerId,
                  SubscriptionPersistenceSupport.MONTH_END,
                  SubscriptionPersistenceSupport.MONTH_END.plusSeconds(86400)));
        });

    assertThat(subscriptions.findById(expiredId).orElseThrow().getStatus())
        .isEqualTo(SubscriptionStatus.EXPIRED);
    assertThat(subscriptions.findByOwnerIdOrderByStartedAtDescIdDesc(ownerId)).hasSize(2);
  }

  @Test
  void failedReplacementAfterExpirationRollsBackOriginalTransition() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID expiredId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionPersistenceSupport.monthly(ownerId, "roll-" + ownerId))
                    .getId());

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status -> {
                      SubscriptionEntity expired = subscriptions.findById(expiredId).orElseThrow();
                      expired.expire(SubscriptionPersistenceSupport.MONTH_END);
                      subscriptions.saveAndFlush(expired);
                      subscriptions.saveAndFlush(
                          SubscriptionEntity.monthly(
                              ownerId,
                              SubscriptionProvider.MOCK,
                              "roll-" + ownerId,
                              SubscriptionPersistenceSupport.MONTH_END,
                              SubscriptionPersistenceSupport.MONTH_END.plusSeconds(86400)));
                    }))
        .isInstanceOf(DataIntegrityViolationException.class);

    assertThat(subscriptions.findById(expiredId).orElseThrow().getStatus())
        .isEqualTo(SubscriptionStatus.ACTIVE);
  }

  private void replaceWithLifetime(UUID ownerId, UUID currentId, String lifetimeProviderId) {
    transactions.executeWithoutResult(
        status -> {
          SubscriptionEntity current = subscriptions.findById(currentId).orElseThrow();
          current.markSuperseded();
          subscriptions.saveAndFlush(current);
          subscriptions.saveAndFlush(
              SubscriptionEntity.lifetime(
                  ownerId,
                  SubscriptionProvider.MOCK,
                  lifetimeProviderId,
                  SubscriptionPersistenceSupport.START.plusSeconds(20)));
        });
  }
}
