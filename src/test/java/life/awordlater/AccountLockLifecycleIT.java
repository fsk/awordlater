package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.repository.AccountLockRepository;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.SqlStatementCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import(AccountLockLifecycleIT.SqlCaptureConfiguration.class)
class AccountLockLifecycleIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired AccountLockRepository accountLocks;
  @Autowired AccountLockService accountLockService;
  @Autowired TransactionTemplate transactions;
  @Autowired EntityManager entityManager;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;

  @BeforeEach
  void clearCapturedSql() {
    sql().clear();
  }

  @Test
  void getReferenceDoesNotSelectAndContainsReflectsProviderAssociation() {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);

    transactions.executeWithoutResult(
        status -> {
          entityManager.clear();
          sql().clear();
          AccountEntity reference = entityManager.getReference(AccountEntity.class, account.id());
          boolean contained = entityManager.contains(reference);
          assertThat(sql().accountSelectCount()).isZero();
          if (contained) {
            assertThat(entityManager.getLockMode(reference)).isEqualTo(LockModeType.NONE);
            assertThat(sql().accountSelectCount()).isZero();
          }
        });
  }

  @Test
  void previouslyLoadedAccountCanBeLockedWithoutASecondSelectWhenAlreadyWriteLocked() {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);

    transactions.executeWithoutResult(
        status -> {
          AccountEntity loaded = accounts.findById(account.id()).orElseThrow();
          assertThat(entityManager.contains(loaded)).isTrue();
          sql().clear();
          assertThat(accountLocks.lockIfPresent(account.id())).isTrue();
          assertThat(sql().accountWriteLockCount()).isEqualTo(1);
          sql().clear();
          assertThat(accountLocks.lockIfPresent(account.id())).isTrue();
          assertThat(sql().accountSelectCount()).isZero();
          assertThat(sql().accountWriteLockCount()).isZero();
        });
  }

  @Test
  void missingAccountReportsAbsenceWithoutBusinessException() {
    UUID missing = UUID.randomUUID();
    transactions.executeWithoutResult(
        status -> assertThat(accountLocks.lockIfPresent(missing)).isFalse());
  }

  @Test
  void deletedAccountAfterAuthenticationBecomesUnauthorized() {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    jdbc.update("delete from accounts where id = ?", account.id());

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status -> accountLockService.lockRequired(account.id())))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.UNAUTHORIZED);
  }

  @Test
  void initializedPersistenceContextDoesNotIssueHiddenAccountSelectOnRelock() {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);

    transactions.executeWithoutResult(
        status -> {
          accountLockService.lockRequired(account.id());
          entityManager.flush();
          sql().clear();
          accountLockService.lockRequired(account.id());
          assertThat(sql().accountSelectCount()).isZero();
        });
  }

  private SqlStatementCapture sql() {
    return (SqlStatementCapture) dataSource;
  }

  @TestConfiguration
  static class SqlCaptureConfiguration {

    @Bean
    static BeanPostProcessor sqlCaptureProcessor() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (bean instanceof DataSource dataSource && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(dataSource);
          }
          return bean;
        }
      };
    }
  }
}
