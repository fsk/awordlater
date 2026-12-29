package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import javax.sql.DataSource;
import life.awordlater.FixedClockConfiguration;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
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
@Import({FixedClockConfiguration.class, SqlCaptureConfiguration.class})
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
    BenchmarkAccounts selector = new BenchmarkAccounts(jdbc);
    List<BenchmarkAccounts.FixtureAccount> premiumAccounts =
        selector.premiumOrdinaryAccounts(DatasetSpec.MEDIUM, 8);
    Map<UUID, ReplayFixtures.PreparedReplay> replayFixtures =
        ReplayFixtures.loadForAccounts(jdbc, premiumAccounts);
    ConcurrentWorkloadRunner runner = new ConcurrentWorkloadRunner(dataSource, jdbc);
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("environment", BenchmarkEnvironment.capture(POSTGRES));
    report.put("dataset", "medium");
    report.put("implementationVariant", "phase-4-3-corrected-harness");
    List<String> failures = new ArrayList<>();

    for (int workers : List.of(1, 5, 10, 20)) {
      report.put(
          "wordCreate" + workers,
          runScenario(runner, workers, false, premiumAccounts, this::createWord, failures));
      report.put(
          "wordCreateSame" + workers,
          runScenario(runner, workers, true, premiumAccounts, this::createWord, failures));
      report.put(
          "planCreate" + workers,
          runScenario(runner, workers, false, premiumAccounts, this::createPlan, failures));
      report.put(
          "planCreateSame" + workers,
          runScenario(runner, workers, true, premiumAccounts, this::createPlan, failures));
      report.put(
          "planReplay" + workers,
          runReplay(runner, workers, false, premiumAccounts, replayFixtures, failures));
      report.put(
          "planReplaySame" + workers,
          runReplay(runner, workers, true, premiumAccounts, replayFixtures, failures));
      report.put(
          "usage" + workers,
          runScenario(runner, workers, false, premiumAccounts, this::chargeUsage, failures));
      report.put(
          "usageSame" + workers,
          runScenario(runner, workers, true, premiumAccounts, this::chargeUsage, failures));
      report.put(
          "mixed" + workers,
          runScenario(runner, workers, false, premiumAccounts, this::mixed, failures));
      report.put(
          "mixedSame" + workers,
          runScenario(runner, workers, true, premiumAccounts, this::mixed, failures));
    }

    report.put("unexpectedScenarioFailures", failures);
    Path output =
        Path.of(
            System.getProperty(
                "performance.concurrent.output",
                "docs/performance/results/phase-4-3-concurrent-workloads.json"));
    Files.createDirectories(output.getParent());
    mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
    assertThat(failures).isEmpty();
  }

  private Map<String, Object> runScenario(
      ConcurrentWorkloadRunner runner,
      int workers,
      boolean sameAccount,
      List<BenchmarkAccounts.FixtureAccount> accounts,
      Work work,
      List<String> failures)
      throws Exception {
    int tasks = Math.max(workers * 4, BenchmarkIterations.fastMode() ? 20 : 100);
    List<Callable<Void>> callables = new ArrayList<>();
    for (int i = 0; i < tasks; i++) {
      BenchmarkAccounts.FixtureAccount account = pick(accounts, sameAccount, i);
      int task = i;
      callables.add(() -> work.run(account, task));
    }
    ConcurrentWorkloadRunner.WorkloadRun run = runner.run(workers, callables);
    Map<String, Object> result = run.stats().toReport();
    result.put("workers", workers);
    result.put("sameAccount", sameAccount);
    result.put("hikari", run.hikari());
    result.put("postgresLocks", run.locks());
    result.put("accountType", "premium");
    result.put("dictionarySize", accounts.getFirst().dictionarySize());
    if (run.stats().hasUnexpectedProblems()) {
      failures.add(workers + "/" + sameAccount + ": " + run.stats().errorSummaries());
    }
    return result;
  }

  private Map<String, Object> runReplay(
      ConcurrentWorkloadRunner runner,
      int workers,
      boolean sameAccount,
      List<BenchmarkAccounts.FixtureAccount> accounts,
      Map<UUID, ReplayFixtures.PreparedReplay> fixtures,
      List<String> failures)
      throws Exception {
    int tasks = Math.max(workers * 4, BenchmarkIterations.fastMode() ? 20 : 100);
    List<Callable<Void>> callables = new ArrayList<>();
    for (int i = 0; i < tasks; i++) {
      BenchmarkAccounts.FixtureAccount account = pick(accounts, sameAccount, i);
      ReplayFixtures.PreparedReplay prepared = fixtures.get(account.id());
      callables.add(
          () -> {
            PlanRequest request = prepared.request();
            planService.createOrReplay(account.principal(), prepared.clientPlanId(), request);
            return null;
          });
    }
    ConcurrentWorkloadRunner.WorkloadRun run = runner.run(workers, callables);
    Map<String, Object> result = run.stats().toReport();
    result.put("workers", workers);
    result.put("sameAccount", sameAccount);
    result.put("hikari", run.hikari());
    result.put("postgresLocks", run.locks());
    result.put("timedOperation", "PlanService.createOrReplay");
    result.put("fixtureSqlIncluded", false);
    if (run.stats().hasUnexpectedProblems()) {
      failures.add("replay " + workers + "/" + sameAccount + ": " + run.stats().errorSummaries());
    }
    return result;
  }

  private Void createWord(BenchmarkAccounts.FixtureAccount account, int task) {
    wordService.add(
        account.principal(),
        new WordRequest(
            "concurrent-" + task + "-" + UUID.randomUUID(), List.of("anlam"), null, null));
    return null;
  }

  private Void createPlan(BenchmarkAccounts.FixtureAccount account, int task) {
    planService.createOrReplay(
        account.principal(),
        UUID.randomUUID(),
        new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 2));
    return null;
  }

  private Void chargeUsage(BenchmarkAccounts.FixtureAccount account, int task) {
    usageService.chargeReminders(account.principal(), Map.of(LocalDate.parse("2026-12-20"), 1));
    return null;
  }

  private Void mixed(BenchmarkAccounts.FixtureAccount account, int task) {
    if (task % 2 == 0) {
      return createWord(account, task);
    }
    return createPlan(account, task);
  }

  private static BenchmarkAccounts.FixtureAccount pick(
      List<BenchmarkAccounts.FixtureAccount> accounts, boolean sameAccount, int index) {
    return sameAccount ? accounts.getFirst() : accounts.get(index % accounts.size());
  }

  @FunctionalInterface
  private interface Work {
    Void run(BenchmarkAccounts.FixtureAccount account, int task);
  }
}
