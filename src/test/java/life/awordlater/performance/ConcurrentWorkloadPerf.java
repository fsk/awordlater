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
import java.util.Set;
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
@org.springframework.test.context.ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(
    properties = "awordlater.payment.mock.enabled=true")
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
    FixtureState state = new FixtureState(jdbc);
    List<BenchmarkAccounts.FixtureAccount> premiumAccounts =
        selector.premiumOrdinaryAccounts(DatasetSpec.MEDIUM, 8);
    Map<UUID, AccountSnapshot> snapshots = snapshot(premiumAccounts, state);
    ConcurrentWorkloadRunner runner = new ConcurrentWorkloadRunner(dataSource, jdbc);
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("environment", BenchmarkEnvironment.capture(POSTGRES));
    report.put("dataset", "medium");
    report.put("implementationVariant", "phase-5-corrected-harness");
    report.put(
        "historicalStatus",
        "Phase 4.3 concurrent workloads reused one mutated MEDIUM fixture and are SUPERSEDED.");
    List<String> failures = new ArrayList<>();

    for (int workers : List.of(1, 5, 10, 20)) {
      report.put(
          "wordCreate" + workers,
          runScenario(
              runner,
              workers,
              false,
              premiumAccounts,
              snapshots,
              selector,
              state,
              this::createWord,
              failures));
      report.put(
          "wordCreateSame" + workers,
          runScenario(
              runner,
              workers,
              true,
              premiumAccounts,
              snapshots,
              selector,
              state,
              this::createWord,
              failures));
      report.put(
          "planCreate" + workers,
          runScenario(
              runner,
              workers,
              false,
              premiumAccounts,
              snapshots,
              selector,
              state,
              this::createPlan,
              failures));
      report.put(
          "planCreateSame" + workers,
          runScenario(
              runner,
              workers,
              true,
              premiumAccounts,
              snapshots,
              selector,
              state,
              this::createPlan,
              failures));
      report.put(
          "planReplay" + workers,
          runReplay(runner, workers, false, premiumAccounts, snapshots, selector, state, failures));
      report.put(
          "planReplaySame" + workers,
          runReplay(runner, workers, true, premiumAccounts, snapshots, selector, state, failures));
      report.put(
          "usage" + workers,
          runScenario(
              runner,
              workers,
              false,
              premiumAccounts,
              snapshots,
              selector,
              state,
              this::chargeUsage,
              failures));
      report.put(
          "usageSame" + workers,
          runScenario(
              runner,
              workers,
              true,
              premiumAccounts,
              snapshots,
              selector,
              state,
              this::chargeUsage,
              failures));
      report.put(
          "mixed" + workers,
          runScenario(
              runner,
              workers,
              false,
              premiumAccounts,
              snapshots,
              selector,
              state,
              this::mixed,
              failures));
      report.put(
          "mixedSame" + workers,
          runScenario(
              runner,
              workers,
              true,
              premiumAccounts,
              snapshots,
              selector,
              state,
              this::mixed,
              failures));
    }

    report.put("unexpectedScenarioFailures", failures);
    Path output =
        Path.of(
            System.getProperty(
                "performance.concurrent.output",
                "docs/performance/results/phase-5-concurrent-workloads.json"));
    Files.createDirectories(output.getParent());
    mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
    assertThat(failures).isEmpty();
  }

  private Map<String, Object> runScenario(
      ConcurrentWorkloadRunner runner,
      int workers,
      boolean sameAccount,
      List<BenchmarkAccounts.FixtureAccount> accounts,
      Map<UUID, AccountSnapshot> snapshots,
      BenchmarkAccounts selector,
      FixtureState state,
      Work work,
      List<String> failures)
      throws Exception {
    Map<String, Integer> initial = restoreAndVerify(accounts, snapshots, selector, state);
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
    result.put("initialCounts", initial);
    result.put("finalCounts", state.tableCounts());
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
      Map<UUID, AccountSnapshot> snapshots,
      BenchmarkAccounts selector,
      FixtureState state,
      List<String> failures)
      throws Exception {
    Map<String, Integer> initial = restoreAndVerify(accounts, snapshots, selector, state);
    Map<UUID, ReplayFixtures.PreparedReplay> fixtures =
        ReplayFixtures.loadForAccounts(jdbc, accounts);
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
    result.put("initialCounts", initial);
    result.put("finalCounts", state.tableCounts());
    if (run.stats().hasUnexpectedProblems()) {
      failures.add("replay " + workers + "/" + sameAccount + ": " + run.stats().errorSummaries());
    }
    return result;
  }

  private Map<String, Integer> restoreAndVerify(
      List<BenchmarkAccounts.FixtureAccount> accounts,
      Map<UUID, AccountSnapshot> snapshots,
      BenchmarkAccounts selector,
      FixtureState state) {
    for (BenchmarkAccounts.FixtureAccount account : accounts) {
      AccountSnapshot snapshot = snapshots.get(account.id());
      state.restoreWords(account.id(), snapshot.wordIds());
      state.restorePlans(account.id(), snapshot.planIds());
      state.restoreUsage(account.id(), snapshot.usage());
      selector.requireDictionarySize(account, account.dictionarySize());
    }
    return state.tableCounts();
  }

  private static Map<UUID, AccountSnapshot> snapshot(
      List<BenchmarkAccounts.FixtureAccount> accounts, FixtureState state) {
    Map<UUID, AccountSnapshot> snapshots = new LinkedHashMap<>();
    for (BenchmarkAccounts.FixtureAccount account : accounts) {
      snapshots.put(
          account.id(),
          new AccountSnapshot(
              state.wordIds(account.id()), state.planIds(account.id()), state.usage(account.id())));
    }
    return snapshots;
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

  private record AccountSnapshot(
      Set<UUID> wordIds, Set<UUID> planIds, List<FixtureState.UsageRow> usage) {}

  @FunctionalInterface
  private interface Work {
    Void run(BenchmarkAccounts.FixtureAccount account, int task);
  }
}
