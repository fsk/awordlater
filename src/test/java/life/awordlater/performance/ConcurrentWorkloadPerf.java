package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import life.awordlater.FixedClockConfiguration;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.dto.request.WordRequest;
import life.awordlater.word.service.WordService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import(FixedClockConfiguration.class)
class ConcurrentWorkloadPerf {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired JdbcTemplate jdbc;
  @Autowired ObjectMapper mapper;
  @Autowired WordService wordService;
  @Autowired PlanService planService;
  @Autowired UsageService usageService;
  @Autowired DataSource dataSource;

  @Test
  void measureConcurrentWorkloads() throws Exception {
    new DatasetGenerator(jdbc).generate(DatasetSpec.MEDIUM);
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("dataset", "medium");
    for (int workers : List.of(1, 5, 10, 20)) {
      report.put("wordCreate" + workers, run(workers, false, this::createWord));
      report.put("wordCreateSame" + workers, run(workers, true, this::createWord));
      report.put("planCreate" + workers, run(workers, false, this::createPlan));
      report.put("planCreateSame" + workers, run(workers, true, this::createPlan));
      report.put("planReplay" + workers, run(workers, false, this::replayPlan));
      report.put("planReplaySame" + workers, run(workers, true, this::replayPlan));
      report.put("usage" + workers, run(workers, false, this::chargeUsage));
      report.put("usageSame" + workers, run(workers, true, this::chargeUsage));
      report.put("mixed" + workers, run(workers, false, this::mixed));
      report.put("mixedSame" + workers, run(workers, true, this::mixed));
    }
    HikariPoolMXBean pool = hikariPool();
    if (pool != null) {
      report.put("hikariActive", pool.getActiveConnections());
      report.put("hikariIdle", pool.getIdleConnections());
      report.put("hikariPending", pool.getThreadsAwaitingConnection());
      report.put("hikariTotal", pool.getTotalConnections());
    }
    Path output =
        Path.of(
            System.getProperty(
                "performance.concurrent.output",
                "docs/performance/results/phase-4-2-concurrent-workloads.json"));
    Files.createDirectories(output.getParent());
    mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
    assertThat(report).isNotEmpty();
  }

  private Map<String, Object> run(int workers, boolean sameAccount, Work work) throws Exception {
    int tasks = workers * 4;
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    List<Future<Sample>> futures = new ArrayList<>();
    try {
      for (int i = 0; i < tasks; i++) {
        int accountNo = sameAccount ? 3 : (i % 8) + 1;
        int task = i;
        futures.add(pool.submit((Callable<Sample>) () -> work.run(accountNo, task)));
      }
      long[] samples = new long[futures.size()];
      int failures = 0;
      int quotaRejections = 0;
      for (int i = 0; i < futures.size(); i++) {
        Sample sample = futures.get(i).get();
        samples[i] = sample.nanos;
        if (sample.quotaRejected) {
          quotaRejections++;
        }
        if (sample.failed) {
          failures++;
        }
      }
      LatencyStats stats = new LatencyStats(samples);
      Map<String, Object> result = new LinkedHashMap<>();
      result.put("samples", stats.samples());
      result.put("p50Ms", stats.p50Ms());
      result.put("p95Ms", stats.p95Ms());
      result.put("p99Ms", stats.p99Ms());
      result.put("failures", failures);
      result.put("quotaRejections", quotaRejections);
      result.put("sameAccount", sameAccount);
      return result;
    } finally {
      pool.shutdownNow();
    }
  }

  private Sample createWord(int accountNo, int task) {
    return timed(
        () ->
            wordService.add(
                premium(accountNo),
                new WordRequest(
                    "concurrent-" + task + "-" + UUID.randomUUID(), List.of("anlam"), null, null)));
  }

  private Sample createPlan(int accountNo, int task) {
    return timed(
        () ->
            planService.createOrReplay(
                premium(accountNo),
                UUID.randomUUID(),
                new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 2)));
  }

  private Sample replayPlan(int accountNo, int task) {
    AccountPrincipal account = premium(accountNo);
    UUID clientPlanId =
        UUID.fromString("41000000-0000-4000-8000-" + String.format("%012x", accountNo));
    return timed(
        () ->
            planService.createOrReplay(
                account,
                clientPlanId,
                new PlanRequest(
                    jdbc.queryForObject(
                            "select start_at from plans where owner_id = ? and client_plan_id = ?",
                            java.sql.Timestamp.class,
                            account.id(),
                            clientPlanId)
                        .toInstant(),
                    jdbc.queryForObject(
                        "select minutes from plans where owner_id = ? and client_plan_id = ?",
                        Integer.class,
                        account.id(),
                        clientPlanId),
                    jdbc.queryForObject(
                        "select reminder_count from plans where owner_id = ? and client_plan_id = ?",
                        Integer.class,
                        account.id(),
                        clientPlanId))));
  }

  private Sample chargeUsage(int accountNo, int task) {
    return timed(
        () ->
            usageService.chargeReminders(
                premium(accountNo), Map.of(LocalDate.parse("2026-12-20"), 1)));
  }

  private Sample mixed(int accountNo, int task) {
    if (task % 2 == 0) {
      return createWord(accountNo, task);
    }
    return createPlan(accountNo, task);
  }

  private Sample timed(Runnable action) {
    long started = System.nanoTime();
    try {
      action.run();
      return new Sample(System.nanoTime() - started, false, false);
    } catch (RuntimeException exception) {
      boolean quota =
          exception instanceof life.awordlater.shared.exception.BusinessException business
              && business.errorCode()
                  == life.awordlater.shared.exception.ErrorCode.DAILY_LIMIT_EXCEEDED;
      return new Sample(System.nanoTime() - started, quota, !quota);
    }
  }

  private AccountPrincipal principal(int accountNo) {
    return new AccountPrincipal(owner(accountNo), ZoneId.of("UTC"), accountNo % 5 == 0);
  }

  private AccountPrincipal premium(int accountNo) {
    return new AccountPrincipal(owner(accountNo), ZoneId.of("UTC"), true);
  }

  private UUID owner(int accountNo) {
    return UUID.fromString("10000000-0000-4000-8000-" + String.format("%012x", accountNo));
  }

  private HikariPoolMXBean hikariPool() {
    if (dataSource instanceof HikariDataSource hikari) {
      return hikari.getHikariPoolMXBean();
    }
    return null;
  }

  @FunctionalInterface
  private interface Work {
    Sample run(int accountNo, int task);
  }

  private record Sample(long nanos, boolean quotaRejected, boolean failed) {}
}
