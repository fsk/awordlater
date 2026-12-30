package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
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
class SubscriptionRollbackIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired SubscriptionRepository subscriptions;
  @Autowired SubscriptionTransactionRepository history;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @Test
  void historyInsertFailureRollsBackSubscriptionCreation() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status -> {
                      var subscription =
                          subscriptions.saveAndFlush(
                              SubscriptionPersistenceSupport.monthly(ownerId, "rb-" + ownerId));
                      history.save(
                          SubscriptionPersistenceSupport.purchaseHistory(
                              ownerId,
                              subscription.getId(),
                              "rb-event-" + ownerId,
                              SubscriptionPersistenceSupport.START));
                      history.save(
                          SubscriptionPersistenceSupport.purchaseHistory(
                              ownerId,
                              subscription.getId(),
                              "rb-event-" + ownerId,
                              SubscriptionPersistenceSupport.START.plusSeconds(1)));
                    }))
        .isInstanceOf(DataIntegrityViolationException.class);

    assertThat(count("subscriptions", ownerId)).isZero();
    assertThat(count("subscription_transactions", ownerId)).isZero();
  }

  @Test
  void laterHistoryFailurePreservesPreviouslyCommittedHistory() {
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    UUID subscriptionId =
        transactions.execute(
            status -> {
              var subscription =
                  subscriptions.saveAndFlush(
                      SubscriptionPersistenceSupport.monthly(ownerId, "keep-" + ownerId));
              history.save(
                  SubscriptionPersistenceSupport.purchaseHistory(
                      ownerId,
                      subscription.getId(),
                      "keep-event-" + ownerId,
                      SubscriptionPersistenceSupport.START));
              return subscription.getId();
            });

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status ->
                        history.save(
                            SubscriptionPersistenceSupport.purchaseHistory(
                                ownerId,
                                subscriptionId,
                                "keep-event-" + ownerId,
                                SubscriptionPersistenceSupport.START.plusSeconds(2)))))
        .isInstanceOf(DataIntegrityViolationException.class);

    assertThat(count("subscriptions", ownerId)).isEqualTo(1);
    assertThat(count("subscription_transactions", ownerId)).isEqualTo(1);
  }

  private int count(String table, UUID ownerId) {
    Integer value =
        jdbc.queryForObject(
            "select count(*) from " + table + " where owner_id = ?", Integer.class, ownerId);
    return value == null ? 0 : value;
  }
}
