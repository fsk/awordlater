package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.FixedClockConfiguration;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.usage.SqlStatementCapture;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class JdbcBatchTuningPerf {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void compareJdbcBatchConfigurations() throws Exception {
    ObjectMapper mapper = new ObjectMapper();
    List<Map<String, Object>> variants = new ArrayList<>();
    for (JdbcVariant variant : variants()) {
      try (ConfigurableApplicationContext context =
          IsolatedBenchmarkSupport.start(POSTGRES, variant.properties())) {
        variants.add(measureVariant(context, variant));
      }
    }
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("environment", BenchmarkEnvironment.capture(POSTGRES));
    report.put("implementationVariant", "isolated-jdbc-batch-configuration");
    report.put("variants", variants);
    Path output =
        Path.of(
            System.getProperty(
                "performance.jdbc.output", "docs/performance/results/phase-4-3-jdbc-batch.json"));
    Files.createDirectories(output.getParent());
    mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
    assertThat(variants).isNotEmpty();
  }

  private List<JdbcVariant> variants() {
    List<JdbcVariant> variants = new ArrayList<>();
    for (int batchSize : List.of(0, 25, 50, 100)) {
      variants.add(new JdbcVariant(batchSize, true, true));
    }
    if (!BenchmarkIterations.fastMode()) {
      variants.add(new JdbcVariant(50, false, true));
      variants.add(new JdbcVariant(50, true, false));
    }
    return variants;
  }

  private Map<String, Object> measureVariant(
      ConfigurableApplicationContext context, JdbcVariant variant) {
    Environment environment = context.getEnvironment();
    JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
    PlanService planService = context.getBean(PlanService.class);
    SqlStatementCapture sql = (SqlStatementCapture) context.getBean(DataSource.class);
    new DatasetGenerator(jdbc).generate(DatasetSpec.SMALL);
    BenchmarkAccounts.FixtureAccount account =
        new BenchmarkAccounts(jdbc).firstPremiumOrdinary(DatasetSpec.SMALL);
    FixtureState state = new FixtureState(jdbc);
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("requestedJdbcBatchSize", variant.batchSize);
    result.put(
        "effectiveJdbcBatchSize",
        environment.getProperty("spring.jpa.properties.hibernate.jdbc.batch_size", "0"));
    result.put(
        "orderInserts",
        environment.getProperty("spring.jpa.properties.hibernate.order_inserts", "false"));
    result.put(
        "orderUpdates",
        environment.getProperty("spring.jpa.properties.hibernate.order_updates", "false"));
    result.put("dataset", account.dataset());
    result.put("accountType", account.accountType());
    result.put("dictionarySize", account.dictionarySize());
    Map<String, Object> plans = new LinkedHashMap<>();
    for (int count : eventCounts()) {
      plans.put("count" + count, measurePlan(planService, sql, state, account, count));
    }
    result.put("plans", plans);
    return result;
  }

  private List<Integer> eventCounts() {
    if (BenchmarkIterations.fastMode()) {
      return List.of(1, 100, 1440);
    }
    return List.of(1, 10, 100, 1440);
  }

  private Map<String, Object> measurePlan(
      PlanService planService,
      SqlStatementCapture sql,
      FixtureState state,
      BenchmarkAccounts.FixtureAccount account,
      int count) {
    Set<UUID> originalPlans = state.planIds(account.id());
    List<FixtureState.UsageRow> usage = state.usage(account.id());
    int minutes = Math.max(count, 12);
    int warmup = BenchmarkIterations.warmup(BenchmarkIterations.Scenario.PLAN_CREATE);
    int samples = BenchmarkIterations.samples(BenchmarkIterations.Scenario.PLAN_CREATE);
    for (int i = 0; i < warmup; i++) {
      planService.createOrReplay(
          account.principal(),
          UUID.randomUUID(),
          new PlanRequest(FixedClockConfiguration.PLAN_START, minutes, count));
      state.restorePlans(account.id(), originalPlans);
      state.restoreUsage(account.id(), usage);
    }
    List<RequestResult> results = new ArrayList<>();
    for (int i = 0; i < samples; i++) {
      UUID clientPlanId = UUID.randomUUID();
      results.add(
          ConcurrentWorkloadRunner.execute(
              () -> {
                planService.createOrReplay(
                    account.principal(),
                    clientPlanId,
                    new PlanRequest(FixedClockConfiguration.PLAN_START, minutes, count));
                return null;
              }));
      if (i < samples - 1) {
        state.restorePlans(account.id(), originalPlans);
        state.restoreUsage(account.id(), usage);
      }
    }
    WorkloadStats stats = new WorkloadStats(results, 1);
    if (stats.hasUnexpectedProblems() || stats.successful() != samples) {
      throw new IllegalStateException("jdbc batch plan failed: " + stats.toReport());
    }
    sql.clear();
    UUID measuredPlan = UUID.randomUUID();
    long started = System.nanoTime();
    var events =
        planService.createOrReplay(
            account.principal(),
            measuredPlan,
            new PlanRequest(FixedClockConfiguration.PLAN_START, minutes, count));
    Map<String, Object> sample = new LinkedHashMap<>();
    sample.put("requestedEventCount", count);
    sample.put("returnedEventCount", events.size());
    sample.put("persistedEventCount", state.eventCount(account.id(), measuredPlan));
    sample.put("instrumentedLatencyMs", (System.nanoTime() - started) / 1_000_000.0);
    sample.put("warmupCount", warmup);
    sample.put("measuredSamples", samples);
    sample.putAll(WorkloadStats.latencyReport(stats.successfulLatency()));
    sample.put("sql", SqlMetrics.capture(sql));
    sample.put("accountWriteLocks", sql.accountWriteLockCount());
    assertThat(events).hasSize(count);
    assertThat(state.eventCount(account.id(), measuredPlan)).isEqualTo(count);
    state.restorePlans(account.id(), originalPlans);
    state.restoreUsage(account.id(), usage);
    return sample;
  }

  private record JdbcVariant(int batchSize, boolean orderInserts, boolean orderUpdates) {
    String[] properties() {
      return new String[] {
        "spring.jpa.properties.hibernate.jdbc.batch_size=" + batchSize,
        "spring.jpa.properties.hibernate.order_inserts=" + orderInserts,
        "spring.jpa.properties.hibernate.order_updates=" + orderUpdates
      };
    }
  }
}
