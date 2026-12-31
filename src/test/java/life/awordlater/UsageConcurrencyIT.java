package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.dto.response.ReminderEventResponse;
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.VocabularyFixtures;
import life.awordlater.word.dto.request.VocabularyWordRequest;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.VocabularyService;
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
class UsageConcurrencyIT {

  private static final int WORKERS = 5;
  private static final LocalDate DAY = LocalDate.parse("2026-12-27");
  private static final LocalDate NEXT_DAY = LocalDate.parse("2026-12-28");

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired UsageService usageService;
  @Autowired VocabularyService vocabularyService;
  @Autowired PlanService planService;
  @Autowired AccountRepository accounts;
  @Autowired WordRepository words;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @Test
  void concurrentWordCreationHonorsDailyLimit() throws Exception {
    AccountPrincipal account = freeAccount();

    Outcome<Void> outcome =
        run(
            14,
            index ->
                () -> {
                  vocabularyService.add(account, wordRequest(index));
                  return null;
                });

    assertThat(outcome.successes()).isEqualTo(10);
    assertThat(outcome.rejections(ErrorCode.DAILY_LIMIT_EXCEEDED)).isEqualTo(4);
    assertThat(outcome.rejected()).isEqualTo(4);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(10);
    assertThat(wordCount(account.id())).isEqualTo(10);
  }

  @Test
  void concurrentReminderChargingHonorsDailyLimit() throws Exception {
    AccountPrincipal account = freeAccount();

    Outcome<Void> outcome =
        run(
            14,
            index ->
                () -> {
                  usageService.chargeReminders(account, Map.of(DAY, 1));
                  return null;
                });

    assertThat(outcome.successes()).isEqualTo(10);
    assertThat(outcome.rejections(ErrorCode.DAILY_LIMIT_EXCEEDED)).isEqualTo(4);
    assertThat(outcome.rejected()).isEqualTo(4);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(10);
  }

  @Test
  void concurrentMixedAdditionAndReminderOperationsStayIndependent() throws Exception {
    AccountPrincipal account = freeAccount();

    Outcome<Void> additions =
        run(
            12,
            index ->
                () -> {
                  vocabularyService.add(account, wordRequest(index));
                  return null;
                });
    Outcome<Void> reminders =
        run(
            12,
            index ->
                () -> {
                  usageService.chargeReminders(account, Map.of(DAY, 1));
                  return null;
                });

    assertThat(additions.successes()).isEqualTo(10);
    assertThat(additions.rejections(ErrorCode.DAILY_LIMIT_EXCEEDED)).isEqualTo(2);
    assertThat(reminders.successes()).isEqualTo(10);
    assertThat(reminders.rejections(ErrorCode.DAILY_LIMIT_EXCEEDED)).isEqualTo(2);
    assertThat(additions.unexpected()).isEmpty();
    assertThat(reminders.unexpected()).isEmpty();
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(10);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(10);
    assertThat(wordCount(account.id())).isEqualTo(10);
  }

  @Test
  void concurrentPremiumOperationsAllSucceedAndRecordUsage() throws Exception {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);

    Outcome<Void> outcome =
        run(
            12,
            index ->
                () -> {
                  vocabularyService.add(account, wordRequest(index));
                  return null;
                });

    assertThat(outcome.successes()).isEqualTo(12);
    assertThat(outcome.rejected()).isZero();
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(12);
    assertThat(wordCount(account.id())).isEqualTo(12);
  }

  @Test
  void concurrentPlanCreationWithSameClientPlanIdIsIdempotent() throws Exception {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.createWord(transactions, words, account.id());
    UUID clientPlanId = UUID.randomUUID();
    PlanRequest request = new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 3);

    Outcome<List<ReminderEventResponse>> outcome =
        run(8, index -> () -> planService.createOrReplay(account, clientPlanId, request));

    assertThat(outcome.successes()).isEqualTo(8);
    assertThat(outcome.rejected()).isZero();
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(planCount(account.id())).isEqualTo(1);
    assertThat(eventCount(account.id())).isEqualTo(3);
    assertThat(totalReminders(account.id())).isEqualTo(3);
    List<ReminderEventResponse> first = outcome.results().getFirst();
    assertThat(outcome.results()).allSatisfy(events -> assertThat(events).isEqualTo(first));
  }

  @Test
  void concurrentConflictingPlanPayloadsKeepSinglePlan() throws Exception {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.createWord(transactions, words, account.id());
    UUID clientPlanId = UUID.randomUUID();
    Instant start = FixedClockConfiguration.PLAN_START;
    PlanRequest first = new PlanRequest(start, 12, 3);
    PlanRequest second = new PlanRequest(start, 12, 4);

    Outcome<List<ReminderEventResponse>> outcome =
        run(
            8,
            index ->
                () ->
                    planService.createOrReplay(
                        account, clientPlanId, index % 2 == 0 ? first : second));

    assertThat(outcome.successes()).isEqualTo(4);
    assertThat(outcome.rejections(ErrorCode.PLAN_IDEMPOTENCY_CONFLICT)).isEqualTo(4);
    assertThat(outcome.rejected()).isEqualTo(4);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(planCount(account.id())).isEqualTo(1);
    int winningCount = persistedReminderCount(account.id());
    assertThat(winningCount).isIn(3, 4);
    assertThat(eventCount(account.id())).isEqualTo(winningCount);
    assertThat(totalReminders(account.id())).isEqualTo(winningCount);
    List<ReminderEventResponse> winner = outcome.results().getFirst();
    assertThat(winner).hasSize(winningCount);
    assertThat(outcome.results()).allSatisfy(events -> assertThat(events).isEqualTo(winner));
  }

  @Test
  void concurrentOperationsAcrossAccountsStayIsolated() throws Exception {
    AccountPrincipal first = freeAccount();
    AccountPrincipal second = freeAccount();

    Outcome<Void> outcome =
        run(
            10,
            index ->
                () -> {
                  AccountPrincipal account = index % 2 == 0 ? first : second;
                  vocabularyService.add(account, wordRequest(index));
                  return null;
                });

    assertThat(outcome.successes()).isEqualTo(10);
    assertThat(outcome.rejected()).isZero();
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.additionCount(jdbc, first.id(), DAY)).isEqualTo(5);
    assertThat(QuotaFixtures.additionCount(jdbc, second.id(), DAY)).isEqualTo(5);
    assertThat(wordCount(first.id())).isEqualTo(5);
    assertThat(wordCount(second.id())).isEqualTo(5);
  }

  @Test
  void concurrentWordAndPlanCreationForSameAccountDoesNotDeadlock() throws Exception {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.createWord(transactions, words, account.id());
    PlanRequest plan = new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 2);

    Outcome<Void> outcome =
        run(
            8,
            index ->
                () -> {
                  if (index % 2 == 0) {
                    vocabularyService.add(account, wordRequest(index));
                  } else {
                    planService.createOrReplay(account, UUID.randomUUID(), plan);
                  }
                  return null;
                });

    assertThat(outcome.successes()).isEqualTo(8);
    assertThat(outcome.rejected()).isZero();
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(wordCount(account.id())).isEqualTo(5);
    assertThat(planCount(account.id())).isEqualTo(4);
    assertThat(eventCount(account.id())).isEqualTo(8);
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(4);
    assertThat(totalReminders(account.id())).isEqualTo(8);
  }

  @Test
  void concurrentMultiDayUsageOperationsStayAtomicPerDay() throws Exception {
    AccountPrincipal account = freeAccount();

    Outcome<Void> outcome =
        run(
            12,
            index ->
                () -> {
                  LocalDate day = index % 2 == 0 ? DAY : NEXT_DAY;
                  usageService.chargeReminders(account, Map.of(day, 1));
                  return null;
                });

    assertThat(outcome.successes()).isEqualTo(12);
    assertThat(outcome.rejected()).isZero();
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(6);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), NEXT_DAY)).isEqualTo(6);
  }

  @Test
  void concurrentTrueMultiDayChargesHonorDailyLimit() throws Exception {
    AccountPrincipal account = freeAccount();

    Outcome<Void> outcome = run(12, index -> () -> chargeBothDays(account, index, 1));

    assertThat(outcome.successes()).isEqualTo(10);
    assertThat(outcome.rejections(ErrorCode.DAILY_LIMIT_EXCEEDED)).isEqualTo(2);
    assertThat(outcome.rejected()).isEqualTo(2);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(10);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), NEXT_DAY)).isEqualTo(10);
  }

  @Test
  void rejectedMultiDayChargeDoesNotConsumeQuotaOnTheOtherDate() throws Exception {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), DAY, 0, 9);

    Outcome<Void> outcome = run(12, index -> () -> chargeBothDays(account, index, 1));

    assertThat(outcome.successes()).isEqualTo(1);
    assertThat(outcome.rejections(ErrorCode.DAILY_LIMIT_EXCEEDED)).isEqualTo(11);
    assertThat(outcome.rejected()).isEqualTo(11);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(10);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), NEXT_DAY)).isEqualTo(1);
    assertThat(usageRowCount(account.id())).isEqualTo(2);
  }

  @Test
  void rejectedMultiDayChargeRollsBackWhenTheSecondDayHasInsufficientQuota() throws Exception {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.seedUsage(jdbc, account.id(), NEXT_DAY, 0, 9);

    Outcome<Void> outcome = run(12, index -> () -> chargeBothDays(account, index, 1));

    assertThat(outcome.successes()).isEqualTo(1);
    assertThat(outcome.rejections(ErrorCode.DAILY_LIMIT_EXCEEDED)).isEqualTo(11);
    assertThat(outcome.rejected()).isEqualTo(11);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(1);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), NEXT_DAY)).isEqualTo(10);
    assertThat(usageRowCount(account.id())).isEqualTo(2);
  }

  private Void chargeBothDays(AccountPrincipal account, int index, int reminders) {
    Map<LocalDate, Integer> charges = new LinkedHashMap<>();
    if (index % 2 == 0) {
      charges.put(DAY, reminders);
      charges.put(NEXT_DAY, reminders);
    } else {
      charges.put(NEXT_DAY, reminders);
      charges.put(DAY, reminders);
    }
    usageService.chargeReminders(account, charges);
    return null;
  }

  private <T> Outcome<T> run(int tasks, TaskFactory<T> factory) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(WORKERS);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<TaskResult<T>>> futures = new ArrayList<>();
    try {
      for (int index = 0; index < tasks; index++) {
        Callable<T> task = factory.create(index);
        futures.add(
            pool.submit(
                () -> {
                  if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("start timeout");
                  }
                  try {
                    return TaskResult.success(task.call());
                  } catch (BusinessException exception) {
                    return TaskResult.rejected(exception.errorCode());
                  } catch (Exception exception) {
                    return TaskResult.unexpected(exception);
                  }
                }));
      }
      start.countDown();
      Outcome<T> outcome = new Outcome<>();
      for (Future<TaskResult<T>> future : futures) {
        outcome.add(future.get(30, TimeUnit.SECONDS));
      }
      return outcome;
    } finally {
      pool.shutdownNow();
      assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
  }

  private AccountPrincipal freeAccount() {
    return QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
  }

  private static VocabularyWordRequest wordRequest(int index) {
    return VocabularyFixtures.word("word-" + index, "anlam");
  }

  private int usageRowCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from usage_daily where owner_id = ?", Integer.class, ownerId);
    return count == null ? 0 : count;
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

  private int persistedReminderCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select reminder_count from plans where owner_id = ?", Integer.class, ownerId);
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

  @FunctionalInterface
  private interface TaskFactory<T> {
    Callable<T> create(int index);
  }

  private record TaskResult<T>(
      T value, boolean succeeded, ErrorCode errorCode, Exception unexpected) {
    static <T> TaskResult<T> success(T value) {
      return new TaskResult<>(value, true, null, null);
    }

    static <T> TaskResult<T> rejected(ErrorCode errorCode) {
      return new TaskResult<>(null, false, errorCode, null);
    }

    static <T> TaskResult<T> unexpected(Exception exception) {
      return new TaskResult<>(null, false, null, exception);
    }
  }

  private static final class Outcome<T> {
    private int successes;
    private int rejected;
    private final List<T> results = new ArrayList<>();
    private final List<ErrorCode> rejectionCodes = new ArrayList<>();
    private final List<Exception> unexpected = new ArrayList<>();

    void add(TaskResult<T> result) {
      if (result.unexpected() != null) {
        unexpected.add(result.unexpected());
        return;
      }
      if (result.succeeded()) {
        successes++;
        results.add(result.value());
        return;
      }
      rejected++;
      rejectionCodes.add(result.errorCode());
    }

    int successes() {
      return successes;
    }

    int rejected() {
      return rejected;
    }

    int rejections(ErrorCode errorCode) {
      return (int) rejectionCodes.stream().filter(errorCode::equals).count();
    }

    List<T> results() {
      return results;
    }

    List<Exception> unexpected() {
      return unexpected;
    }
  }
}
