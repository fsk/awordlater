package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
@Import(EntitlementClockConfiguration.class)
class EntitlementConcurrencyIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionRepository subscriptions;
  @Autowired EntitlementService entitlements;
  @Autowired TransactionTemplate transactions;
  @Autowired PlatformTransactionManager transactionManager;
  @Autowired JdbcTemplate jdbc;

  @Test
  void committedActivationAndRevocationBecomeVisibleToLaterResolves() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();

    UUID subscriptionId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(SubscriptionPersistenceSupport.monthly(ownerId, "act-" + ownerId))
                    .getId());
    SubscriptionPersistenceSupport.insertPaidCoverage(
        jdbc,
        ownerId,
        subscriptionId,
        life.awordlater.subscription.model.SubscriptionPlan.MONTHLY,
        SubscriptionPersistenceSupport.START,
        SubscriptionPersistenceSupport.MONTH_END);
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();

    transactions.executeWithoutResult(
        status ->
            subscriptions
                .findById(subscriptionId)
                .orElseThrow()
                .revoke(EntitlementClockConfiguration.NOW));
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
  }

  @Test
  void uncommittedAndRolledBackChangesStayInvisible() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    CountDownLatch inserted = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<?> writer =
          pool.submit(
              () -> {
                TransactionTemplate writerTx = new TransactionTemplate(transactionManager);
                writerTx.executeWithoutResult(
                    status -> {
                      var saved =
                          subscriptions.saveAndFlush(
                              SubscriptionPersistenceSupport.monthly(ownerId, "unc-" + ownerId));
                      SubscriptionPersistenceSupport.insertPaidCoverage(
                          jdbc,
                          ownerId,
                          saved.getId(),
                          life.awordlater.subscription.model.SubscriptionPlan.MONTHLY,
                          SubscriptionPersistenceSupport.START,
                          SubscriptionPersistenceSupport.MONTH_END);
                      inserted.countDown();
                      await(release);
                      status.setRollbackOnly();
                    });
              });
      await(inserted);
      assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
      release.countDown();
      writer.get(15, TimeUnit.SECONDS);
      assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
      Integer count =
          jdbc.queryForObject(
              "select count(*) from subscriptions where owner_id = ?", Integer.class, ownerId);
      assertThat(count).isZero();
    } catch (Exception exception) {
      throw new IllegalStateException(exception);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void concurrentReadersDoNotMutateSubscriptionState() throws Exception {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID readId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(
                        SubscriptionPersistenceSupport.monthly(ownerId, "read-" + ownerId))
                    .getId());
    SubscriptionPersistenceSupport.insertPaidCoverage(
        jdbc,
        ownerId,
        readId,
        life.awordlater.subscription.model.SubscriptionPlan.MONTHLY,
        SubscriptionPersistenceSupport.START,
        SubscriptionPersistenceSupport.MONTH_END);
    ExecutorService pool = Executors.newFixedThreadPool(6);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Boolean>> futures = new ArrayList<>();
    try {
      for (int index = 0; index < 6; index++) {
        futures.add(
            pool.submit(
                () -> {
                  await(start);
                  return entitlements.resolve(ownerId).isPremium();
                }));
      }
      start.countDown();
      for (Future<Boolean> future : futures) {
        assertThat(future.get(15, TimeUnit.SECONDS)).isTrue();
      }
    } finally {
      pool.shutdownNow();
    }
    Integer version =
        jdbc.queryForObject(
            "select version from subscriptions where owner_id = ?", Integer.class, ownerId);
    String status =
        jdbc.queryForObject(
            "select status from subscriptions where owner_id = ?", String.class, ownerId);
    assertThat(version).isZero();
    assertThat(status).isEqualTo("ACTIVE");
  }

  @Test
  void supersededHistoryNeverGrantsPremium() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID monthlyId =
        transactions.execute(
            status ->
                subscriptions
                    .saveAndFlush(SubscriptionPersistenceSupport.monthly(ownerId, "sup-" + ownerId))
                    .getId());
    transactions.executeWithoutResult(
        status -> {
          SubscriptionEntity monthly = subscriptions.findById(monthlyId).orElseThrow();
          monthly.markSuperseded();
          subscriptions.saveAndFlush(monthly);
          var lifetime =
              subscriptions.saveAndFlush(
                  SubscriptionEntity.lifetime(
                      ownerId,
                      SubscriptionProvider.MOCK,
                      "sup-l-" + ownerId,
                      EntitlementClockConfiguration.NOW));
          SubscriptionPersistenceSupport.insertPaidCoverage(
              jdbc,
              ownerId,
              lifetime.getId(),
              life.awordlater.subscription.model.SubscriptionPlan.LIFETIME,
              EntitlementClockConfiguration.NOW,
              null);
        });
    assertThat(entitlements.resolve(ownerId).isPremium()).isTrue();
    transactions.executeWithoutResult(
        status -> {
          SubscriptionEntity lifetime =
              subscriptions
                  .findByOwnerIdAndStatusIn(
                      ownerId,
                      java.util.List.of(
                          life.awordlater.subscription.model.SubscriptionStatus.ACTIVE))
                  .getFirst();
          lifetime.revoke(EntitlementClockConfiguration.NOW);
          subscriptions.saveAndFlush(lifetime);
        });
    assertThat(entitlements.resolve(ownerId).isPremium()).isFalse();
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("latch timeout");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(exception);
    }
  }
}
