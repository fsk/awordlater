package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.entity.UsageDailyEntity;
import life.awordlater.usage.repository.UsageDailyRepository;
import life.awordlater.usage.service.UsageService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import(FixedClockConfiguration.class)
@org.springframework.test.context.ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(
    properties = "awordlater.payment.mock.enabled=true")
class UsageQuotaIT {

  private static final LocalDate DAY = LocalDate.parse("2026-12-27");

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired UsageService usageService;
  @Autowired PlanService planService;
  @Autowired UsageDailyRepository usage;
  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired EntityManager entityManager;

  @Test
  void firstValidInsertCreatesCounters() {
    AccountPrincipal account = freeAccount();

    usageService.chargeWordAddition(account);

    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), currentDay(account))).isEqualTo(1);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), currentDay(account))).isZero();
  }

  @Test
  void firstInsertExceedingLimitIsRejectedWithoutRow() {
    AccountPrincipal account = freeAccount();

    assertThatThrownBy(() -> usageService.chargeReminders(account, Map.of(DAY, 11)))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);

    assertThat(rowCount(account.id(), DAY)).isZero();
  }

  @Test
  void exactLimitInsertSucceeds() {
    AccountPrincipal account = freeAccount();

    usageService.chargeReminders(account, Map.of(DAY, 10));

    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(10);
  }

  @Test
  void subsequentSuccessfulUpdateAccumulates() {
    AccountPrincipal account = freeAccount();
    usageService.chargeReminders(account, Map.of(DAY, 4));

    usageService.chargeReminders(account, Map.of(DAY, 3));

    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(7);
  }

  @Test
  void subsequentRejectedUpdateLeavesCountersAndCreatedAtUnchanged() {
    AccountPrincipal account = freeAccount();
    usageService.chargeReminders(account, Map.of(DAY, 9));
    Timestamp createdAt = timestamp(account.id(), DAY, "created_at");
    Timestamp updatedAt = timestamp(account.id(), DAY, "updated_at");

    assertThatThrownBy(() -> usageService.chargeReminders(account, Map.of(DAY, 2)))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);

    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(9);
    assertThat(timestamp(account.id(), DAY, "created_at")).isEqualTo(createdAt);
    assertThat(timestamp(account.id(), DAY, "updated_at")).isEqualTo(updatedAt);
  }

  @Test
  void additionAndReminderCountersAreIndependent() {
    AccountPrincipal account = freeAccount();
    LocalDate today = currentDay(account);
    for (int index = 0; index < 10; index++) {
      usageService.chargeWordAddition(account);
    }

    usageService.chargeReminders(account, Map.of(today, 10));

    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), today)).isEqualTo(10);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), today)).isEqualTo(10);
  }

  @Test
  void premiumChargesMayExceedFreeLimit() {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);

    usageService.chargeReminders(account, Map.of(DAY, 25));

    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(25);
  }

  @Test
  void successfulUpdateKeepsCreatedAtAndAdvancesUpdatedAt() {
    AccountPrincipal account = freeAccount();
    usageService.chargeReminders(account, Map.of(DAY, 1));
    Timestamp createdAt = timestamp(account.id(), DAY, "created_at");
    Timestamp firstUpdated = timestamp(account.id(), DAY, "updated_at");

    usageService.chargeReminders(account, Map.of(DAY, 1));

    assertThat(timestamp(account.id(), DAY, "created_at")).isEqualTo(createdAt);
    assertThat(timestamp(account.id(), DAY, "updated_at").toInstant())
        .isAfterOrEqualTo(firstUpdated.toInstant());
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(2);
  }

  @Test
  void separateAccountsAndDatesDoNotShareCounters() {
    AccountPrincipal first = freeAccount();
    AccountPrincipal second = freeAccount();
    LocalDate otherDay = DAY.plusDays(1);

    usageService.chargeReminders(first, Map.of(DAY, 4));
    usageService.chargeReminders(second, Map.of(DAY, 6));
    usageService.chargeReminders(first, Map.of(otherDay, 2));

    assertThat(QuotaFixtures.reminderCount(jdbc, first.id(), DAY)).isEqualTo(4);
    assertThat(QuotaFixtures.reminderCount(jdbc, second.id(), DAY)).isEqualTo(6);
    assertThat(QuotaFixtures.reminderCount(jdbc, first.id(), otherDay)).isEqualTo(2);
  }

  @Test
  void nativeChargeDoesNotRequirePersistenceContextClearForFreshReads() {
    AccountPrincipal account = freeAccount();
    transactions.executeWithoutResult(
        status -> {
          usageService.chargeReminders(account, Map.of(DAY, 2));
          assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(2);
        });
    assertThat(usage.findByOwnerIdAndUsageDate(account.id(), DAY).orElseThrow().getReminderCount())
        .isEqualTo(2);
  }

  @Test
  void previouslyLoadedUsageEntityStaysStaleWhileCurrentUsageReadsDatabase() {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 1, 1);

    transactions.executeWithoutResult(
        status -> {
          UsageDailyEntity managed =
              usage.findByOwnerIdAndUsageDate(account.id(), DAY).orElseThrow();
          AccountEntity lockedAccount = accounts.findByIdForUpdate(account.id()).orElseThrow();
          assertThat(managed.getReminderCount()).isEqualTo(1);

          usageService.chargeReminders(account, Map.of(DAY, 2));

          assertThat(managed.getReminderCount()).isEqualTo(1);
          assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(3);
          assertThat(usageService.currentUsage(account).used().reminders()).isEqualTo(3);
          assertThat(entityManager.contains(managed)).isTrue();
          assertThat(entityManager.contains(lockedAccount)).isTrue();
        });
  }

  @Test
  void rejectedChargeLeavesManagedAndDatabaseStateUnchanged() {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 0, 9);

    transactions.execute(
        status -> {
          UsageDailyEntity managed =
              usage.findByOwnerIdAndUsageDate(account.id(), DAY).orElseThrow();
          assertThatThrownBy(() -> usageService.chargeReminders(account, Map.of(DAY, 2)))
              .isInstanceOf(BusinessException.class)
              .extracting(exception -> ((BusinessException) exception).errorCode())
              .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);
          assertThat(managed.getReminderCount()).isEqualTo(9);
          assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(9);
          assertThat(usageService.currentUsage(account).used().reminders()).isEqualTo(9);
          assertThat(entityManager.contains(managed)).isTrue();
          status.setRollbackOnly();
          return null;
        });
  }

  @Test
  void missingAccountIsRejectedBeforeQuotaWrites() {
    AccountPrincipal account = freeAccount();
    jdbc.update("delete from accounts where id = ?", account.id());

    assertThatThrownBy(() -> usageService.chargeWordAddition(account))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.UNAUTHORIZED);
    assertThatThrownBy(
            () ->
                planService.createOrReplay(
                    account,
                    UUID.randomUUID(),
                    new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 2)))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.UNAUTHORIZED);
    assertThat(rowCount(account.id(), DAY)).isZero();
  }

  private AccountPrincipal freeAccount() {
    return QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
  }

  private LocalDate currentDay(AccountPrincipal account) {
    return usageService.currentUsage(account).day();
  }

  private int rowCount(UUID ownerId, LocalDate day) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from usage_daily where owner_id = ? and usage_date = ?",
            Integer.class,
            ownerId,
            day);
    return count == null ? 0 : count;
  }

  private Timestamp timestamp(UUID ownerId, LocalDate day, String column) {
    return jdbc.queryForObject(
        "select " + column + " from usage_daily where owner_id = ? and usage_date = ?",
        Timestamp.class,
        ownerId,
        day);
  }
}
