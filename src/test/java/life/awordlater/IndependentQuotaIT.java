package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.service.UsageService;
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
@Import(FixedClockConfiguration.class)
class IndependentQuotaIT {

  private static final LocalDate DAY = LocalDate.parse("2026-12-27");

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired UsageService usage;
  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @Test
  void reminderSucceedsAfterDowngradeWhenOnlyAdditionsExceedFreeLimit() {
    AccountPrincipal account = premiumAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 50, 0);
    downgrade(account.id());

    usage.chargeReminders(account, Map.of(DAY, 1));

    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(50);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(1);
  }

  @Test
  void wordAdditionSucceedsAfterDowngradeWhenOnlyRemindersExceedFreeLimit() {
    AccountPrincipal account = premiumAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 0, 50);
    downgrade(account.id());

    usage.chargeWordAddition(account);

    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(1);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(50);
  }

  @Test
  void remainingReminderAllowanceSurvivesExceededAdditions() {
    AccountPrincipal account = premiumAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 50, 5);
    downgrade(account.id());

    for (int index = 0; index < 5; index++) {
      usage.chargeReminders(account, Map.of(DAY, 1));
    }
    assertThatThrownBy(() -> usage.chargeReminders(account, Map.of(DAY, 1)))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);

    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(50);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(10);
  }

  @Test
  void remainingAdditionAllowanceSurvivesExceededReminders() {
    AccountPrincipal account = premiumAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 5, 50);
    downgrade(account.id());

    for (int index = 0; index < 5; index++) {
      usage.chargeWordAddition(account);
    }
    assertThatThrownBy(() -> usage.chargeWordAddition(account))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);

    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(10);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(50);
  }

  @Test
  void bothCountersAboveFreeLimitsRejectOnlyTheIncrementedCounter() {
    AccountPrincipal account = premiumAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 50, 50);
    downgrade(account.id());

    assertThatThrownBy(() -> usage.chargeWordAddition(account))
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);
    assertThatThrownBy(() -> usage.chargeReminders(account, Map.of(DAY, 1)))
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(50);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(50);
  }

  @Test
  void bothCountersAtFreeLimitsRejectFurtherCharges() {
    AccountPrincipal account = premiumAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 10, 10);
    downgrade(account.id());

    assertThatThrownBy(() -> usage.chargeWordAddition(account))
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);
    assertThatThrownBy(() -> usage.chargeReminders(account, Map.of(DAY, 1)))
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);
  }

  @Test
  void exceededCounterDoesNotBlockTheUnusedCounter() {
    AccountPrincipal account = premiumAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 11, 0);
    downgrade(account.id());

    usage.chargeReminders(account, Map.of(DAY, 1));

    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(1);
  }

  @Test
  void concurrentIndependentChargesAfterDowngradeStayWithinRemainingAllowance() throws Exception {
    AccountPrincipal account = premiumAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 50, 8);
    downgrade(account.id());
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<String> first = pool.submit(() -> chargeReminder(start, account));
      Future<String> second = pool.submit(() -> chargeReminder(start, account));
      start.countDown();
      assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("OK");
      assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo("OK");
      assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(10);
      assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(50);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void multiDayRemindersIgnoreUnrelatedExceededAdditions() {
    AccountPrincipal account = premiumAccount();
    LocalDate next = DAY.plusDays(1);
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 50, 0);
    QuotaFixtures.seedUsage(jdbc, account.id(), next, 40, 0);
    downgrade(account.id());

    usage.chargeReminders(account, Map.of(DAY, 2, next, 3));

    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(2);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), next)).isEqualTo(3);
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(50);
  }

  @Test
  void rollbackRestoresTheValidCounterWhenTheOtherDayFails() {
    AccountPrincipal account = premiumAccount();
    LocalDate next = DAY.plusDays(1);
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 50, 0);
    QuotaFixtures.seedUsage(jdbc, account.id(), next, 0, 10);
    downgrade(account.id());

    assertThatThrownBy(() -> usage.chargeReminders(account, Map.of(DAY, 1, next, 1)))
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);

    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isZero();
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), next)).isEqualTo(10);
  }

  private String chargeReminder(CountDownLatch start, AccountPrincipal account) throws Exception {
    start.await(10, TimeUnit.SECONDS);
    try {
      usage.chargeReminders(account, Map.of(DAY, 1));
      return "OK";
    } catch (BusinessException exception) {
      if (exception.errorCode() == ErrorCode.DAILY_LIMIT_EXCEEDED) {
        return "LIMIT";
      }
      throw exception;
    }
  }

  private AccountPrincipal premiumAccount() {
    return QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
  }

  private void downgrade(UUID ownerId) {
    jdbc.update(
        """
        update subscriptions
        set status = 'EXPIRED',
            expires_at = ?,
            auto_renew_enabled = false,
            updated_at = now()
        where owner_id = ?
        """,
        java.sql.Timestamp.from(java.time.Instant.parse("2026-12-01T00:00:00Z")),
        ownerId);
    jdbc.update(
        """
        update subscription_transactions
        set coverage_end_at = ?
        where owner_id = ? and coverage_end_at is not null
        """,
        java.sql.Timestamp.from(java.time.Instant.parse("2026-12-01T00:00:00Z")),
        ownerId);
  }
}
