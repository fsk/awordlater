package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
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
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.dto.request.WordRequest;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.WordService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class UsageConcurrencyIT {

  private static final int WORKERS = 5;
  private static final LocalDate DAY = LocalDate.parse("2026-12-27");
  private static final LocalDate NEXT_DAY = LocalDate.parse("2026-12-28");

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired UsageService usageService;
  @Autowired WordService wordService;
  @Autowired PlanService planService;
  @Autowired AccountRepository accounts;
  @Autowired WordRepository words;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @Test
  void concurrentWordCreationHonorsDailyLimit() throws Exception {
    AccountPrincipal account = freeAccount();
    LocalDate today = usageService.currentUsage(account).day();

    Outcome outcome =
        run(
            14,
            index ->
                () -> {
                  wordService.add(account, wordRequest(index));
                  return ErrorCode.CONFLICT;
                });

    assertThat(outcome.successes()).isEqualTo(10);
    assertThat(outcome.rejections(ErrorCode.DAILY_LIMIT_EXCEEDED)).isEqualTo(4);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), today)).isEqualTo(10);
    assertThat(wordCount(account.id())).isEqualTo(10);
  }

  @Test
  void concurrentReminderChargingHonorsDailyLimit() throws Exception {
    AccountPrincipal account = freeAccount();

    Outcome outcome =
        run(
            14,
            index ->
                () -> {
                  usageService.chargeReminders(account, Map.of(DAY, 1));
                  return ErrorCode.CONFLICT;
                });

    assertThat(outcome.successes()).isEqualTo(10);
    assertThat(outcome.rejections(ErrorCode.DAILY_LIMIT_EXCEEDED)).isEqualTo(4);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(10);
  }

  @Test
  void concurrentMixedAdditionAndReminderOperationsStayIndependent() throws Exception {
    AccountPrincipal account = freeAccount();
    LocalDate today = usageService.currentUsage(account).day();

    Outcome additions =
        run(
            12,
            index ->
                () -> {
                  wordService.add(account, wordRequest(index));
                  return ErrorCode.CONFLICT;
                });
    Outcome reminders =
        run(
            12,
            index ->
                () -> {
                  usageService.chargeReminders(account, Map.of(today, 1));
                  return ErrorCode.CONFLICT;
                });

    assertThat(additions.successes()).isEqualTo(10);
    assertThat(additions.rejections(ErrorCode.DAILY_LIMIT_EXCEEDED)).isEqualTo(2);
    assertThat(reminders.successes()).isEqualTo(10);
    assertThat(reminders.rejections(ErrorCode.DAILY_LIMIT_EXCEEDED)).isEqualTo(2);
    assertThat(additions.unexpected()).isEmpty();
    assertThat(reminders.unexpected()).isEmpty();
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), today)).isEqualTo(10);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), today)).isEqualTo(10);
  }

  @Test
  void concurrentPremiumOperationsAllSucceedAndRecordUsage() throws Exception {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", true);
    LocalDate today = usageService.currentUsage(account).day();

    Outcome outcome =
        run(
            12,
            index ->
                () -> {
                  wordService.add(account, wordRequest(index));
                  return ErrorCode.CONFLICT;
                });

    assertThat(outcome.successes()).isEqualTo(12);
    assertThat(outcome.rejected()).isZero();
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), today)).isEqualTo(12);
    assertThat(wordCount(account.id())).isEqualTo(12);
  }

  @Test
  void concurrentPlanCreationWithSameClientPlanIdIsIdempotent() throws Exception {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.createWord(transactions, words, account.id());
    UUID clientPlanId = UUID.randomUUID();
    PlanRequest request = new PlanRequest(Instant.now().plusSeconds(120), 12, 3);

    Outcome outcome =
        run(
            8,
            index ->
                () -> {
                  planService.createOrReplay(account, clientPlanId, request);
                  return ErrorCode.CONFLICT;
                });

    assertThat(outcome.successes()).isEqualTo(8);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(planCount(account.id())).isEqualTo(1);
    assertThat(totalReminders(account.id())).isEqualTo(3);
  }

  @Test
  void concurrentConflictingPlanPayloadsKeepSinglePlan() throws Exception {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.createWord(transactions, words, account.id());
    UUID clientPlanId = UUID.randomUUID();
    Instant start = Instant.now().plusSeconds(120);
    PlanRequest first = new PlanRequest(start, 12, 3);
    PlanRequest second = new PlanRequest(start, 12, 4);

    Outcome outcome =
        run(
            8,
            index ->
                () -> {
                  planService.createOrReplay(
                      account, clientPlanId, index % 2 == 0 ? first : second);
                  return ErrorCode.CONFLICT;
                });

    assertThat(outcome.successes() + outcome.rejections(ErrorCode.CONFLICT)).isEqualTo(8);
    assertThat(outcome.successes()).isGreaterThanOrEqualTo(1);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(planCount(account.id())).isEqualTo(1);
    int charged = totalReminders(account.id());
    assertThat(charged).isIn(3, 4);
  }

  @Test
  void concurrentOperationsAcrossAccountsStayIsolated() throws Exception {
    AccountPrincipal first = freeAccount();
    AccountPrincipal second = freeAccount();
    LocalDate today = usageService.currentUsage(first).day();

    Outcome outcome =
        run(
            10,
            index ->
                () -> {
                  AccountPrincipal account = index % 2 == 0 ? first : second;
                  wordService.add(account, wordRequest(index));
                  return ErrorCode.CONFLICT;
                });

    assertThat(outcome.successes()).isEqualTo(10);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.additionCount(jdbc, first.id(), today)).isEqualTo(5);
    assertThat(QuotaFixtures.additionCount(jdbc, second.id(), today)).isEqualTo(5);
    assertThat(wordCount(first.id())).isEqualTo(5);
    assertThat(wordCount(second.id())).isEqualTo(5);
  }

  @Test
  void concurrentWordAndPlanCreationForSameAccountDoesNotDeadlock() throws Exception {
    AccountPrincipal account = freeAccount();
    QuotaFixtures.createWord(transactions, words, account.id());
    LocalDate today = usageService.currentUsage(account).day();
    PlanRequest plan = new PlanRequest(Instant.now().plusSeconds(120), 12, 2);

    Outcome outcome =
        run(
            8,
            index ->
                () -> {
                  if (index % 2 == 0) {
                    wordService.add(account, wordRequest(index));
                  } else {
                    planService.createOrReplay(account, UUID.randomUUID(), plan);
                  }
                  return ErrorCode.CONFLICT;
                });

    assertThat(outcome.unexpected()).isEmpty();
    assertThat(outcome.successes() + outcome.rejected()).isEqualTo(8);
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), today))
        .isEqualTo(wordCount(account.id()) - 1);
    assertThat(totalReminders(account.id())).isEqualTo(planCount(account.id()) * 2);
  }

  @Test
  void concurrentMultiDayUsageOperationsStayAtomicPerDay() throws Exception {
    AccountPrincipal account = freeAccount();

    Outcome outcome =
        run(
            12,
            index ->
                () -> {
                  LocalDate day = index % 2 == 0 ? DAY : NEXT_DAY;
                  usageService.chargeReminders(account, Map.of(day, 1));
                  return ErrorCode.CONFLICT;
                });

    assertThat(outcome.successes()).isEqualTo(12);
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(6);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), NEXT_DAY)).isEqualTo(6);
  }

  private Outcome run(int tasks, TaskFactory factory) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(WORKERS);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<TaskResult>> futures = new ArrayList<>();
    try {
      for (int index = 0; index < tasks; index++) {
        Callable<ErrorCode> task = factory.create(index);
        futures.add(
            pool.submit(
                () -> {
                  if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("start timeout");
                  }
                  try {
                    task.call();
                    return TaskResult.success();
                  } catch (BusinessException exception) {
                    return TaskResult.rejected(exception.errorCode());
                  } catch (Exception exception) {
                    return TaskResult.unexpected(exception);
                  }
                }));
      }
      start.countDown();
      Outcome outcome = new Outcome();
      for (Future<TaskResult> future : futures) {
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

  private static WordRequest wordRequest(int index) {
    return new WordRequest("word-" + index, List.of("anlam"), null, null);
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

  private int totalReminders(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select coalesce(sum(reminder_count), 0) from usage_daily where owner_id = ?",
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  @FunctionalInterface
  private interface TaskFactory {
    Callable<ErrorCode> create(int index);
  }

  private record TaskResult(boolean succeeded, ErrorCode errorCode, Exception unexpected) {
    static TaskResult success() {
      return new TaskResult(true, null, null);
    }

    static TaskResult rejected(ErrorCode errorCode) {
      return new TaskResult(false, errorCode, null);
    }

    static TaskResult unexpected(Exception exception) {
      return new TaskResult(false, null, exception);
    }
  }

  private static final class Outcome {
    private int successes;
    private int rejected;
    private final List<ErrorCode> rejectionCodes = new ArrayList<>();
    private final List<Exception> unexpected = new ArrayList<>();

    void add(TaskResult result) {
      if (result.unexpected() != null) {
        unexpected.add(result.unexpected());
        return;
      }
      if (result.succeeded()) {
        successes++;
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

    List<Exception> unexpected() {
      return unexpected;
    }
  }
}
