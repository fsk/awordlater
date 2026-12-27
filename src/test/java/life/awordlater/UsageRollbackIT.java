package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.entity.PlanEntity;
import life.awordlater.plan.repository.PlanRepository;
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.WordService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import(FixedClockConfiguration.class)
class UsageRollbackIT {

  private static final LocalDate DAY_ONE = LocalDate.parse("2026-12-27");
  private static final LocalDate DAY_TWO = LocalDate.parse("2026-12-28");
  private static final String PLAN_INSERT_FAILURE = "AWORDLATER_TEST_PLAN_INSERT";

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired UsageService usageService;
  @Autowired WordService wordService;
  @Autowired PlanService planService;
  @Autowired AccountRepository accounts;
  @Autowired WordRepository words;
  @Autowired PlanRepository plans;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @AfterEach
  void dropTestTriggers() {
    jdbc.execute("drop trigger if exists awordlater_fail_plan_insert on plans");
    jdbc.execute("drop function if exists awordlater_fail_plan_insert()");
  }

  @Test
  void wordServiceAddRollsBackQuotaWhenPersistenceFails() {
    AccountPrincipal account = freeAccount();
    LocalDate today = usageService.currentUsage(account).day();
    QuotaFixtures.seedUsage(jdbc, account.id(), today, 2, 0);

    assertThatThrownBy(
            () ->
                wordService.add(
                    account,
                    new life.awordlater.word.dto.request.WordRequest(
                        "Eventually", List.of(" "), List.of("Ultimately"), null)))
        .satisfies(UsageRollbackIT::assertBlankMeaningConstraint);

    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), today)).isEqualTo(2);
    assertThat(wordCount(account.id())).isZero();
    assertThat(meaningCount(account.id())).isZero();
    assertThat(synonymCount(account.id())).isZero();
    assertThat(usageRowCount(account.id())).isEqualTo(1);
  }

  @Test
  void planServiceCreateRollsBackQuotaWhenPersistenceFails() {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.createWord(transactions, words, account.id());
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY_ONE, 0, 1);
    installPlanInsertFailure();

    assertThatThrownBy(
            () ->
                planService.createOrReplay(
                    account,
                    UUID.randomUUID(),
                    new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 2)))
        .satisfies(UsageRollbackIT::assertPlanInsertTriggerFailure);

    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY_ONE)).isEqualTo(1);
    assertThat(planCount(account.id())).isZero();
    assertThat(eventCount(account.id())).isZero();
    assertThat(orphanEventCount()).isZero();
  }

  @Test
  void wordPersistenceFailureRollsBackQuotaCharge() {
    AccountPrincipal account = freeAccount();
    LocalDate today = usageService.currentUsage(account).day();

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status -> {
                      usageService.chargeWordAddition(account);
                      words.saveAndFlush(
                          WordEntity.builder()
                              .ownerId(account.id())
                              .word(" ")
                              .language(null)
                              .meanings(List.of("anlam"))
                              .synonyms(null)
                              .build());
                    }))
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(thrown -> assertCheckConstraint(thrown, "ck_words_word_not_blank"));

    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), today)).isZero();
    assertThat(wordCount(account.id())).isZero();
  }

  @Test
  void planPersistenceFailureRollsBackQuotaCharge() {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.createWord(transactions, words, account.id());

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status -> {
                      usageService.chargeReminders(account, Map.of(DAY_ONE, 2));
                      plans.saveAndFlush(
                          PlanEntity.builder()
                              .ownerId(account.id())
                              .clientPlanId(UUID.randomUUID())
                              .startAt(Instant.parse("2030-01-01T08:00:00Z"))
                              .minutes(0)
                              .reminderCount(1)
                              .build());
                    }))
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(thrown -> assertCheckConstraint(thrown, "ck_plans_count_lte_minutes"));

    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY_ONE)).isZero();
    assertThat(planCount(account.id())).isZero();
    assertThat(eventCount(account.id())).isZero();
  }

  @Test
  void secondDailyChargeFailureRollsBackTheFirstDay() {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY_ONE, 0, 5);
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY_TWO, 0, 9);

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status -> {
                      usageService.chargeReminders(account, Map.of(DAY_ONE, 3, DAY_TWO, 2));
                      plans.save(
                          PlanEntity.builder()
                              .ownerId(account.id())
                              .clientPlanId(UUID.randomUUID())
                              .startAt(Instant.parse("2030-01-01T08:00:00Z"))
                              .minutes(12)
                              .reminderCount(5)
                              .build());
                    }))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);

    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY_ONE)).isEqualTo(5);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY_TWO)).isEqualTo(9);
    assertThat(planCount(account.id())).isZero();
    assertThat(eventCount(account.id())).isZero();
  }

  @Test
  void duplicatePlanReplayDoesNotModifyQuota() {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.createWord(transactions, words, account.id());
    UUID clientPlanId = UUID.randomUUID();
    PlanRequest request = new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 2);

    var first = planService.createOrReplay(account, clientPlanId, request);
    int remindersAfterCreate = totalReminders(account.id());
    var replay = planService.createOrReplay(account, clientPlanId, request);

    assertThat(replay).isEqualTo(first);
    assertThat(totalReminders(account.id())).isEqualTo(remindersAfterCreate);
    assertThat(planCount(account.id())).isEqualTo(1);
  }

  @Test
  void rejectedWordCreationLeavesNoPartialRecords() {
    AccountPrincipal account = freeAccount();
    LocalDate today = usageService.currentUsage(account).day();
    QuotaFixtures.seedUsage(jdbc, account.id(), today, 10, 0);

    assertThatThrownBy(
            () ->
                wordService.add(
                    account,
                    new life.awordlater.word.dto.request.WordRequest(
                        "Eventually", List.of("Sonunda"), null, null)))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);

    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), today)).isEqualTo(10);
    assertThat(wordCount(account.id())).isZero();
  }

  private static void assertBlankMeaningConstraint(Throwable thrown) {
    assertCheckConstraint(thrown, "ck_word_meanings_not_blank");
  }

  private static void assertCheckConstraint(Throwable thrown, String constraint) {
    PSQLException postgres = findCause(thrown, PSQLException.class);
    assertThat(postgres.getSQLState()).isEqualTo("23514");
    assertThat(postgres.getServerErrorMessage().getConstraint()).isEqualTo(constraint);
  }

  private static void assertPlanInsertTriggerFailure(Throwable thrown) {
    PSQLException postgres = findCause(thrown, PSQLException.class);
    assertThat(postgres.getSQLState()).isEqualTo("P0001");
    assertThat(postgres.getMessage()).contains(PLAN_INSERT_FAILURE);
  }

  private static <T extends Throwable> T findCause(Throwable thrown, Class<T> type) {
    Throwable current = thrown;
    while (current != null) {
      if (type.isInstance(current)) {
        return type.cast(current);
      }
      if (current.getCause() == current) {
        break;
      }
      current = current.getCause();
    }
    throw new AssertionError("Expected cause " + type.getName(), thrown);
  }

  private void installPlanInsertFailure() {
    jdbc.execute(
        """
        create or replace function awordlater_fail_plan_insert() returns trigger as $$
        begin
          raise exception 'AWORDLATER_TEST_PLAN_INSERT';
        end;
        $$ language plpgsql
        """);
    jdbc.execute(
        """
        create trigger awordlater_fail_plan_insert
        before insert on plans
        for each row execute function awordlater_fail_plan_insert()
        """);
  }

  private AccountPrincipal freeAccount() {
    return QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
  }

  private int wordCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ?", Integer.class, ownerId);
    return count == null ? 0 : count;
  }

  private int planCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from plans where owner_id = ?", Integer.class, ownerId);
    return count == null ? 0 : count;
  }

  private int eventCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*)
            from plan_events events
            join plans plan on plan.id = events.plan_id
            where plan.owner_id = ?
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private int meaningCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*)
            from word_meanings meanings
            join words word on word.id = meanings.word_id
            where word.owner_id = ?
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private int synonymCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*)
            from word_synonyms synonyms
            join words word on word.id = synonyms.word_id
            where word.owner_id = ?
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private int usageRowCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from usage_daily where owner_id = ?", Integer.class, ownerId);
    return count == null ? 0 : count;
  }

  private int orphanEventCount() {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*)
            from plan_events events
            left join plans plan on plan.id = events.plan_id
            where plan.id is null
            """,
            Integer.class);
    return count == null ? 0 : count;
  }

  private int totalReminders(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select coalesce(sum(reminder_count), 0) from usage_daily where owner_id = ?",
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }
}
