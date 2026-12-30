package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.subscription.SubscriptionConcurrencyClassifier;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.repository.SubscriptionTransactionRepository;
import org.junit.jupiter.api.BeforeEach;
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
class SubscriptionConcurrencyIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionRepository subscriptions;
  @Autowired SubscriptionTransactionRepository history;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired PersistenceExceptionClassifier persistenceClassifier;

  private SubscriptionConcurrencyClassifier classifier;

  @BeforeEach
  void createClassifier() {
    classifier = new SubscriptionConcurrencyClassifier(persistenceClassifier);
  }

  @Test
  void concurrentIdenticalProviderEventsInsertOnce() throws Exception {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId = persistMonthly(ownerId, "evt-" + ownerId);
    Outcome outcome =
        run(
            8,
            classifier::duplicateProviderEvent,
            index ->
                () -> {
                  transactions.executeWithoutResult(
                      status ->
                          history.save(
                              SubscriptionPersistenceSupport.purchaseHistory(
                                  ownerId,
                                  subscriptionId,
                                  "same-event-" + ownerId,
                                  SubscriptionPersistenceSupport.START)));
                  return null;
                });

    assertThat(outcome.successes).isEqualTo(1);
    assertThat(outcome.conflicts).isEqualTo(7);
    assertThat(outcome.unexpected).isEmpty();
    assertThat(historyCount(ownerId)).isEqualTo(1);
  }

  @Test
  void concurrentConflictingProviderEventsStillInsertOnce() throws Exception {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId = persistMonthly(ownerId, "cfl-" + ownerId);
    Outcome outcome =
        run(
            6,
            classifier::duplicateProviderEvent,
            index ->
                () -> {
                  transactions.executeWithoutResult(
                      status ->
                          history.save(
                              SubscriptionPersistenceSupport.purchaseHistory(
                                  ownerId,
                                  subscriptionId,
                                  "conflict-" + ownerId,
                                  SubscriptionPersistenceSupport.START.plusSeconds(index))));
                  return null;
                });

    assertThat(outcome.successes).isEqualTo(1);
    assertThat(outcome.conflicts).isEqualTo(5);
    assertThat(outcome.unexpected).isEmpty();
    assertThat(historyCount(ownerId)).isEqualTo(1);
  }

  @Test
  void concurrentActiveSubscriptionsConflictForOneOwnerAndSucceedForDifferentOwners()
      throws Exception {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    Outcome sameOwner =
        run(
            6,
            classifier::duplicateOccupyingSubscription,
            index ->
                () -> {
                  transactions.executeWithoutResult(
                      status ->
                          subscriptions.saveAndFlush(
                              SubscriptionPersistenceSupport.monthly(
                                  ownerId, "same-" + ownerId + "-" + index)));
                  return null;
                });
    assertThat(sameOwner.successes).isEqualTo(1);
    assertThat(sameOwner.conflicts).isEqualTo(5);
    assertThat(sameOwner.unexpected).isEmpty();
    assertThat(occupyingCount(ownerId)).isEqualTo(1);

    UUID first = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID second = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    Outcome different =
        run(
            2,
            classifier::duplicateOccupyingSubscription,
            index ->
                () -> {
                  UUID owner = index == 0 ? first : second;
                  transactions.executeWithoutResult(
                      status ->
                          subscriptions.saveAndFlush(
                              SubscriptionPersistenceSupport.monthly(owner, "diff-" + owner)));
                  return null;
                });
    assertThat(different.successes).isEqualTo(2);
    assertThat(different.conflicts).isZero();
    assertThat(occupyingCount(first)).isEqualTo(1);
    assertThat(occupyingCount(second)).isEqualTo(1);
  }

  @Test
  void concurrentOptimisticUpdatesConflict() throws Exception {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId = persistMonthly(ownerId, "opt-" + ownerId);
    CountDownLatch loaded = new CountDownLatch(2);
    CountDownLatch proceed = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Future<Boolean>> futures = new ArrayList<>();
      for (int index = 0; index < 2; index++) {
        int current = index;
        futures.add(
            pool.submit(
                () -> {
                  transactions.executeWithoutResult(
                      status -> {
                        SubscriptionEntity entity =
                            subscriptions.findByIdAndOwnerId(subscriptionId, ownerId).orElseThrow();
                        loaded.countDown();
                        await(proceed);
                        entity.disableAutoRenewal(
                            SubscriptionPersistenceSupport.START.plusSeconds(current + 1));
                        subscriptions.saveAndFlush(entity);
                      });
                  return true;
                }));
      }
      if (!loaded.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("load latch timeout");
      }
      proceed.countDown();
      int successes = 0;
      int conflicts = 0;
      List<Throwable> unexpected = new ArrayList<>();
      for (Future<Boolean> future : futures) {
        try {
          future.get(15, TimeUnit.SECONDS);
          successes++;
        } catch (Exception exception) {
          if (classifier.optimisticLock(exception)) {
            conflicts++;
          } else {
            unexpected.add(exception);
          }
        }
      }
      assertThat(successes).isEqualTo(1);
      assertThat(conflicts).isEqualTo(1);
      assertThat(unexpected).isEmpty();
      assertThat(subscriptions.findById(subscriptionId).orElseThrow().getVersion()).isEqualTo(1L);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void concurrentReplacementAttemptsLeaveOneActiveLifetime() throws Exception {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID monthlyId = persistMonthly(ownerId, "rep-" + ownerId);
    Outcome outcome =
        run(
            4,
            classifier::replacementConflict,
            index ->
                () -> {
                  transactions.executeWithoutResult(
                      status -> {
                        SubscriptionEntity monthly =
                            subscriptions.findByIdAndOwnerId(monthlyId, ownerId).orElseThrow();
                        if (monthly.occupiesEntitlementSlot()) {
                          monthly.markSuperseded();
                          subscriptions.saveAndFlush(monthly);
                        }
                        subscriptions.saveAndFlush(
                            SubscriptionEntity.lifetime(
                                ownerId,
                                SubscriptionProvider.MOCK,
                                "life-" + ownerId + "-" + index,
                                SubscriptionPersistenceSupport.START.plusSeconds(index + 1)));
                      });
                  return null;
                });

    assertThat(outcome.successes).isEqualTo(1);
    assertThat(outcome.conflicts).isEqualTo(3);
    assertThat(outcome.unexpected).isEmpty();
    assertThat(occupyingCount(ownerId)).isEqualTo(1);
    Integer lifetime =
        jdbc.queryForObject(
            """
            select count(*) from subscriptions
            where owner_id = ? and plan = 'LIFETIME' and status = 'ACTIVE'
            """,
            Integer.class,
            ownerId);
    assertThat(lifetime).isEqualTo(1);
  }

  private UUID persistMonthly(UUID ownerId, String providerSubscriptionId) {
    return transactions.execute(
        status ->
            subscriptions
                .saveAndFlush(
                    SubscriptionPersistenceSupport.monthly(ownerId, providerSubscriptionId))
                .getId());
  }

  private int historyCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from subscription_transactions where owner_id = ?",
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

  @Test
  void unrelatedPersistenceFailuresAreNotClassifiedAsConcurrencyConflicts() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    DataIntegrityViolationException foreignKey =
        catchIntegrity(
            () ->
                SubscriptionPersistenceSupport.insertMonthly(
                    jdbc, UUID.randomUUID(), "ACTIVE", "missing-owner"));
    DataIntegrityViolationException check =
        catchIntegrity(
            () ->
                jdbc.update(
                    """
                    insert into subscriptions(
                        id, owner_id, plan, status, provider, started_at, expires_at,
                        auto_renew_enabled, created_at, updated_at, version)
                    values (?, ?, 'WEEKLY', 'ACTIVE', 'MOCK', ?, ?, true, ?, ?, 0)
                    """,
                    UUID.randomUUID(),
                    ownerId,
                    java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                    java.sql.Timestamp.from(SubscriptionPersistenceSupport.MONTH_END),
                    java.sql.Timestamp.from(SubscriptionPersistenceSupport.START),
                    java.sql.Timestamp.from(SubscriptionPersistenceSupport.START)));
    DataIntegrityViolationException generic =
        new DataIntegrityViolationException("unrelated integrity failure");

    assertThat(classifier.duplicateProviderEvent(foreignKey)).isFalse();
    assertThat(classifier.duplicateOccupyingSubscription(foreignKey)).isFalse();
    assertThat(classifier.replacementConflict(foreignKey)).isFalse();
    assertThat(classifier.duplicateProviderEvent(check)).isFalse();
    assertThat(classifier.duplicateOccupyingSubscription(check)).isFalse();
    assertThat(classifier.optimisticLock(check)).isFalse();
    assertThat(classifier.duplicateProviderEvent(generic)).isFalse();
    assertThat(classifier.duplicateOccupyingSubscription(generic)).isFalse();
    assertThat(classifier.optimisticLock(new IllegalStateException("boom"))).isFalse();
  }

  private DataIntegrityViolationException catchIntegrity(Runnable action) {
    try {
      action.run();
      throw new IllegalStateException("expected integrity failure");
    } catch (DataIntegrityViolationException exception) {
      return exception;
    }
  }

  private Outcome run(int workers, ConflictPredicate conflicts, TaskFactory factory)
      throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Boolean>> futures = new ArrayList<>();
    try {
      for (int index = 0; index < workers; index++) {
        int current = index;
        futures.add(
            pool.submit(
                () -> {
                  await(start);
                  factory.create(current).call();
                  return true;
                }));
      }
      start.countDown();
      Outcome outcome = new Outcome();
      for (Future<Boolean> future : futures) {
        try {
          future.get(15, TimeUnit.SECONDS);
          outcome.successes++;
        } catch (Exception exception) {
          if (conflicts.test(exception)) {
            outcome.conflicts++;
          } else {
            outcome.unexpected.add(exception);
          }
        }
      }
      return outcome;
    } finally {
      pool.shutdownNow();
    }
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

  @FunctionalInterface
  private interface TaskFactory {
    Callable<Void> create(int index);
  }

  @FunctionalInterface
  private interface ConflictPredicate {
    boolean test(Throwable throwable);
  }

  private static final class Outcome {
    private int successes;
    private int conflicts;
    private final List<Throwable> unexpected = new ArrayList<>();
  }
}
