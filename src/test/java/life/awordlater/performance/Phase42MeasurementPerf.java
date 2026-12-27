package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import jakarta.persistence.EntityManagerFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import life.awordlater.FixedClockConfiguration;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.service.SessionAccountLookup;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.SqlStatementCapture;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.dto.request.WordRequest;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.WordService;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import({FixedClockConfiguration.class, Phase42MeasurementPerf.SqlCaptureConfiguration.class})
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class Phase42MeasurementPerf {

  private static final int WARMUP = 3;
  private static final int ITERATIONS = 8;

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired JdbcTemplate jdbc;
  @Autowired ObjectMapper mapper;
  @Autowired WordService wordService;
  @Autowired WordRepository words;
  @Autowired PlanService planService;
  @Autowired UsageService usageService;
  @Autowired SessionAccountLookup sessions;
  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired EntityManagerFactory entityManagerFactory;
  @Autowired DataSource dataSource;

  @Test
  void collectMeasurements() throws Exception {
    DatasetGenerator generator = new DatasetGenerator(jdbc);
    ExplainCollector explains = new ExplainCollector(jdbc, mapper);
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("environment", environment());
    List<Map<String, Object>> datasets = new ArrayList<>();
    List<String> limitations = new ArrayList<>();

    for (DatasetSpec spec : DatasetSpec.values()) {
      try {
        datasets.add(measureDataset(generator, explains, spec));
      } catch (Exception exception) {
        limitations.add(
            spec.id + ": " + exception.getClass().getSimpleName() + " " + exception.getMessage());
        if (spec == DatasetSpec.SMALL || spec == DatasetSpec.MEDIUM) {
          throw exception;
        }
      }
    }

    report.put("datasets", datasets);
    report.put("limitations", limitations);
    Path output =
        Path.of(
            System.getProperty(
                "performance.output", "docs/performance/results/phase-4-2-measurements.json"));
    Files.createDirectories(output.getParent());
    mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
    assertThat(datasets).isNotEmpty();
  }

  private Map<String, Object> measureDataset(
      DatasetGenerator generator, ExplainCollector explains, DatasetSpec spec) throws Exception {
    Map<String, Object> generated = generator.generate(spec);
    Map<String, Object> dataset = new LinkedHashMap<>(generated);
    UUID ordinaryOwner = ordinaryOwner(1);
    UUID heavyOwner =
        spec.heavyPremiumWords > 0
            ? UUID.fromString("10000000-0000-4000-8000-00000000ffff")
            : ordinaryOwner;
    AccountPrincipal ordinary = principal(ordinaryOwner, false);
    AccountPrincipal heavy = principal(heavyOwner, spec.heavyPremiumWords > 0);

    dataset.put("wordListingOrdinary", measureWordListing(ordinary, spec.wordsPerOrdinaryAccount));
    if (spec.heavyPremiumWords > 0 || spec.wordsPerOrdinaryAccount >= 1_000) {
      dataset.put(
          "wordListingLargeDictionary",
          measureWordListing(
              heavy,
              spec.heavyPremiumWords > 0 ? spec.heavyPremiumWords : spec.wordsPerOrdinaryAccount));
    }
    dataset.put("wordIdProjection", measureWordIds(heavyOwner));
    dataset.put("sessionLookup", measureSessionLookup());
    dataset.put("usage", measureUsage(ordinary));
    dataset.put("wordWrites", measureWordWrites());
    dataset.put("planCreation", measurePlanCreation(spec));
    dataset.put("planReplay", measurePlanReplay(ordinaryOwner));
    dataset.put("executionPlans", collectPlans(explains, ordinaryOwner));
    dataset.put("candidateIndexes", evaluateCandidateIndexes(explains, ordinaryOwner));
    dataset.put("concurrency", measureConcurrency());
    dataset.put("schedulingAllIds", measureIdLoadCost(heavyOwner));
    return dataset;
  }

  private Map<String, Object> measureWordListing(AccountPrincipal account, int expectedWords) {
    Statistics statistics = statistics();
    warmup(() -> wordService.list(account));
    long[] samples = new long[ITERATIONS];
    int sqlCount = 0;
    long entityLoads = 0;
    long collectionLoads = 0;
    long collectionFetches = 0;
    int returned = 0;
    int payloadBytes = 0;
    for (int i = 0; i < ITERATIONS; i++) {
      sql().clear();
      statistics.clear();
      long started = System.nanoTime();
      var response = wordService.list(account);
      samples[i] = System.nanoTime() - started;
      sqlCount = sql().statements().size();
      entityLoads = statistics.getEntityLoadCount();
      collectionLoads = statistics.getCollectionLoadCount();
      collectionFetches = statistics.getCollectionFetchCount();
      returned = response.size();
      payloadBytes = approximateJsonSize(response);
    }
    Map<String, Object> result = latency("wordListing", samples);
    result.put("sqlStatements", sqlCount);
    result.put("entityLoads", entityLoads);
    result.put("collectionLoads", collectionLoads);
    result.put("collectionFetches", collectionFetches);
    result.put("meaningQueries", countSql("word_meanings"));
    result.put("synonymQueries", countSql("word_synonyms"));
    result.put("returnedWords", returned);
    result.put("expectedWords", expectedWords);
    result.put("serializedBytes", payloadBytes);
    result.put(
        "heapUsedBytes", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
    return result;
  }

  private Map<String, Object> measureWordIds(UUID ownerId) {
    Statistics statistics = statistics();
    warmup(() -> transactions.executeWithoutResult(status -> words.findIdsByOwnerId(ownerId)));
    long[] samples = new long[ITERATIONS];
    int returned = 0;
    long entityLoads = 0;
    long collectionLoads = 0;
    for (int i = 0; i < ITERATIONS; i++) {
      statistics.clear();
      sql().clear();
      long started = System.nanoTime();
      List<UUID> ids = transactions.execute(status -> words.findIdsByOwnerId(ownerId));
      samples[i] = System.nanoTime() - started;
      returned = ids == null ? 0 : ids.size();
      entityLoads =
          statistics.getEntityStatistics("life.awordlater.word.entity.WordEntity").getLoadCount();
      collectionLoads = statistics.getCollectionLoadCount();
    }
    Map<String, Object> result = latency("wordIdProjection", samples);
    result.put("returnedIds", returned);
    result.put("entityLoads", entityLoads);
    result.put("collectionLoads", collectionLoads);
    result.put("sqlStatements", sql().statements().size());
    return result;
  }

  private Map<String, Object> measureSessionLookup() {
    String validDigest =
        jdbc.queryForObject(
            "select token_digest from sessions where expires_at > ? order by token_digest limit 1",
            String.class,
            java.sql.Timestamp.from(FixedClockConfiguration.NOW));
    String expiredDigest =
        jdbc.queryForObject(
            "select token_digest from sessions where expires_at <= ? order by token_digest limit 1",
            String.class,
            java.sql.Timestamp.from(FixedClockConfiguration.NOW));
    String missingDigest = "b".repeat(64);
    Instant now = FixedClockConfiguration.NOW;
    warmup(() -> sessions.findActiveByTokenDigest(validDigest, now));
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("valid", timeLookup(validDigest, now));
    result.put("expired", timeLookup(expiredDigest, now));
    result.put("missing", timeLookup(missingDigest, now));
    result.put(
        "joinCandidate",
        timeJdbc(
            """
            select a.id, a.time_zone, a.premium
            from sessions s
            join accounts a on a.id = s.owner_id
            where s.token_digest = ? and s.expires_at > ?
            """,
            validDigest,
            java.sql.Timestamp.from(now)));
    return result;
  }

  private Map<String, Object> timeLookup(String digest, Instant now) {
    sql().clear();
    long started = System.nanoTime();
    var found = sessions.findActiveByTokenDigest(digest, now);
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("latencyMs", (System.nanoTime() - started) / 1_000_000.0);
    result.put("present", found.isPresent());
    result.put("sqlStatements", sql().statements().size());
    return result;
  }

  private Map<String, Object> timeJdbc(String sql, Object... args) {
    long started = System.nanoTime();
    jdbc.query(sql, rs -> {}, args);
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("latencyMs", (System.nanoTime() - started) / 1_000_000.0);
    result.put("sqlStatements", 1);
    return result;
  }

  private Map<String, Object> measureUsage(AccountPrincipal account) {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("currentUsage", timeCall(() -> usageService.currentUsage(account)));
    LocalDate day = LocalDate.parse("2026-12-27");
    jdbc.update("delete from usage_daily where owner_id = ? and usage_date = ?", account.id(), day);
    result.put(
        "initialInsert", timeCall(() -> usageService.chargeReminders(account, Map.of(day, 1))));
    result.put(
        "existingUpdate", timeCall(() -> usageService.chargeReminders(account, Map.of(day, 1))));
    result.put(
        "premiumUpdate",
        timeCall(
            () ->
                usageService.chargeReminders(
                    new AccountPrincipal(account.id(), account.zone(), true), Map.of(day, 1))));
    result.put(
        "multiDay",
        timeCall(
            () ->
                usageService.chargeReminders(
                    new AccountPrincipal(account.id(), account.zone(), true),
                    Map.of(day, 1, day.plusDays(1), 1))));
    return result;
  }

  private Map<String, Object> measureWordWrites() {
    AccountPrincipal account =
        new AccountPrincipal(ordinaryOwner(2), java.time.ZoneId.of("UTC"), true);
    Map<String, Object> result = new LinkedHashMap<>();
    var created =
        wordService.add(
            account, new WordRequest("perf-create", List.of("anlam"), List.of("syn"), "en"));
    result.put(
        "create",
        timeCall(
            () ->
                wordService.add(
                    account, new WordRequest("perf-create-2", List.of("anlam"), null, "en"))));
    result.put(
        "updateMeanings",
        timeCall(
            () ->
                wordService.edit(
                    account,
                    created.id(),
                    new WordRequest("perf-create", List.of("yeni"), List.of("syn"), "en"))));
    result.put(
        "updateSynonyms",
        timeCall(
            () ->
                wordService.edit(
                    account,
                    created.id(),
                    new WordRequest("perf-create", List.of("yeni"), List.of("syn2"), "en"))));
    sql().clear();
    wordService.edit(
        account,
        created.id(),
        new WordRequest("perf-create", List.of("yeni"), List.of("syn2"), "en"));
    result.put("unchangedCollectionsSql", sql().statements());
    result.put("delete", timeCall(() -> wordService.remove(account, created.id())));
    return result;
  }

  private Map<String, Object> measurePlanCreation(DatasetSpec spec) {
    AccountPrincipal premium =
        new AccountPrincipal(ordinaryOwner(1), java.time.ZoneId.of("UTC"), true);
    Map<String, Object> result = new LinkedHashMap<>();
    for (int count : List.of(1, 5, 10, 100, 1440)) {
      int minutes = Math.max(count, 12);
      UUID planId = UUID.randomUUID();
      sql().clear();
      long started = System.nanoTime();
      var events =
          planService.createOrReplay(
              premium, planId, new PlanRequest(FixedClockConfiguration.PLAN_START, minutes, count));
      Map<String, Object> sample = new LinkedHashMap<>();
      sample.put("latencyMs", (System.nanoTime() - started) / 1_000_000.0);
      sample.put("events", events.size());
      sample.put("sqlStatements", sql().statements().size());
      sample.put("accountWriteLocks", sql().accountWriteLockCount());
      sample.put("wordIdQueries", countSql("from words"));
      result.put("count" + count, sample);
    }
    return result;
  }

  private Map<String, Object> measurePlanReplay(UUID ownerId) {
    AccountPrincipal premium = new AccountPrincipal(ownerId, java.time.ZoneId.of("UTC"), true);
    Map<String, Object> result = new LinkedHashMap<>();
    for (int count : List.of(1, 10, 100, 1440)) {
      UUID planId = UUID.randomUUID();
      int minutes = Math.max(count, 12);
      PlanRequest request = new PlanRequest(FixedClockConfiguration.PLAN_START, minutes, count);
      planService.createOrReplay(premium, planId, request);
      int remindersBefore = totalReminders(ownerId);
      sql().clear();
      long started = System.nanoTime();
      var events = planService.createOrReplay(premium, planId, request);
      Map<String, Object> sample = new LinkedHashMap<>();
      sample.put("latencyMs", (System.nanoTime() - started) / 1_000_000.0);
      sample.put("events", events.size());
      sample.put("sqlStatements", sql().statements().size());
      sample.put("quotaUnchanged", totalReminders(ownerId) == remindersBefore);
      result.put("count" + count, sample);
    }
    return result;
  }

  private List<Map<String, Object>> collectPlans(ExplainCollector explains, UUID ownerId) {
    UUID wordId =
        jdbc.queryForObject("select id from words where owner_id = ? limit 1", UUID.class, ownerId);
    UUID planId =
        jdbc.queryForObject("select id from plans where owner_id = ? limit 1", UUID.class, ownerId);
    List<Map<String, Object>> plans = new ArrayList<>();
    plans.add(
        explains.explain(
            "wordListing",
            "select * from words where owner_id = ? order by updated_at desc",
            ownerId));
    plans.add(explains.explain("wordIds", "select id from words where owner_id = ?", ownerId));
    plans.add(
        explains.explain(
            "wordByIdAndOwner",
            "select * from words where id = ? and owner_id = ?",
            wordId,
            ownerId));
    plans.add(
        explains.explain("meanings", "select * from word_meanings where word_id = ?", wordId));
    plans.add(
        explains.explain("synonyms", "select * from word_synonyms where word_id = ?", wordId));
    plans.add(
        explains.explain(
            "sessionByDigest",
            "select * from sessions where token_digest = ? and expires_at > ?",
            validDigestForPlan(ownerId),
            java.sql.Timestamp.from(FixedClockConfiguration.NOW)));
    plans.add(
        explains.explain("sessionByOwner", "select * from sessions where owner_id = ?", ownerId));
    plans.add(
        explains.explain(
            "accountByEmail", "select * from accounts where email = ?", "user1@example.org"));
    plans.add(explains.explain("accountById", "select * from accounts where id = ?", ownerId));
    plans.add(
        explains.explain(
            "planByOwnerClient",
            "select * from plans where owner_id = ? and client_plan_id = ?",
            ownerId,
            UUID.fromString("41000000-0000-4000-8000-000000000001")));
    plans.add(
        explains.explain("planEvents", "select * from plan_events where plan_id = ?", planId));
    plans.add(
        explains.explain(
            "usageLookup",
            "select addition_count, reminder_count from usage_daily where owner_id = ? and usage_date = ?",
            ownerId,
            java.sql.Date.valueOf("2026-12-27")));
    plans.add(
        explains.explain(
            "wordListingProjection",
            """
            select w.id, w.word, w.language, w.synonyms_specified
            from words w
            where w.owner_id = ?
            order by w.updated_at desc
            """,
            ownerId));
    plans.add(
        explains.explain(
            "sessionAccountJoin",
            """
            select a.id, a.time_zone, a.premium
            from sessions s
            join accounts a on a.id = s.owner_id
            where s.token_digest = ? and s.expires_at > ?
            """,
            validDigestForPlan(ownerId),
            java.sql.Timestamp.from(FixedClockConfiguration.NOW)));
    plans.add(explainUsageUpsert(ownerId));
    return plans;
  }

  private Map<String, Object> explainUsageUpsert(UUID ownerId) {
    return jdbc.execute(
        (java.sql.Connection connection) -> {
          boolean original = connection.getAutoCommit();
          connection.setAutoCommit(false);
          try (java.sql.PreparedStatement statement =
              connection.prepareStatement(
                  """
                  explain (analyze, buffers, format json)
                  insert into usage_daily(
                      id, owner_id, usage_date, addition_count, reminder_count, created_at, updated_at
                  )
                  select
                      gen_random_uuid(), ?, date '2026-12-26', 1, 0, now(), now()
                  where 1 >= 0
                    and 0 >= 0
                    and (1 > 0 or 0 > 0)
                    and (
                      false
                      or (
                        1 <= 10
                        and 0 <= 10
                      )
                    )
                  on conflict (owner_id, usage_date) do update set
                      addition_count = usage_daily.addition_count + excluded.addition_count,
                      reminder_count = usage_daily.reminder_count + excluded.reminder_count,
                      updated_at = excluded.updated_at
                  where excluded.addition_count >= 0
                    and excluded.reminder_count >= 0
                    and (
                      false
                      or (
                        usage_daily.addition_count + excluded.addition_count <= 10
                        and usage_daily.reminder_count + excluded.reminder_count <= 10
                      )
                    )
                  """)) {
            statement.setObject(1, ownerId);
            try (java.sql.ResultSet rs = statement.executeQuery()) {
              String json = rs.next() ? rs.getString(1) : "[]";
              var root = mapper.readTree(json).get(0);
              var plan = root.get("Plan");
              Map<String, Object> summary = new LinkedHashMap<>();
              summary.put("name", "usageUpsert");
              summary.put("planningTimeMs", root.path("Planning Time").asDouble());
              summary.put("executionTimeMs", root.path("Execution Time").asDouble());
              summary.put("nodeType", plan.path("Node Type").asText());
              summary.put("actualRows", plan.path("Actual Rows").asDouble());
              summary.put("planRows", plan.path("Plan Rows").asDouble());
              summary.put("sharedHitBlocks", plan.path("Shared Hit Blocks").asInt());
              summary.put("sharedReadBlocks", plan.path("Shared Read Blocks").asInt());
              summary.put("rowsRemovedByFilter", plan.path("Rows Removed by Filter").asInt());
              summary.put("tempReadBlocks", plan.path("Temp Read Blocks").asInt());
              summary.put("tempWrittenBlocks", plan.path("Temp Written Blocks").asInt());
              summary.put("plan", mapper.readValue(json, Object.class));
              return summary;
            }
          } catch (Exception exception) {
            throw new IllegalStateException(exception);
          } finally {
            connection.rollback();
            connection.setAutoCommit(original);
          }
        });
  }

  private Map<String, Object> evaluateCandidateIndexes(ExplainCollector explains, UUID ownerId) {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put(
        "sessionsOwnerBefore",
        explains.explain("sessionsOwner", "select * from sessions where owner_id = ?", ownerId));
    jdbc.execute("create index tmp_sessions_owner on sessions(owner_id)");
    jdbc.execute("analyze sessions");
    result.put(
        "sessionsOwnerAfter",
        explains.explain("sessionsOwner", "select * from sessions where owner_id = ?", ownerId));
    result.put("sessionsOwnerSize", indexSize("tmp_sessions_owner"));
    jdbc.execute("drop index tmp_sessions_owner");

    result.put(
        "wordsOwnerIdBefore",
        explains.explain("wordIds", "select id from words where owner_id = ?", ownerId));
    jdbc.execute("create index tmp_words_owner_id on words(owner_id, id)");
    jdbc.execute("analyze words");
    result.put(
        "wordsOwnerIdAfter",
        explains.explain("wordIds", "select id from words where owner_id = ?", ownerId));
    result.put("wordsOwnerIdSize", indexSize("tmp_words_owner_id"));
    jdbc.execute("drop index tmp_words_owner_id");

    result.put(
        "wordsOwnerUpdatedCoveringBefore",
        explains.explain(
            "wordListing",
            "select * from words where owner_id = ? order by updated_at desc",
            ownerId));
    jdbc.execute(
        "create index tmp_words_owner_updated_covering on words(owner_id, updated_at desc) include (id)");
    jdbc.execute("analyze words");
    result.put(
        "wordsOwnerUpdatedCoveringAfter",
        explains.explain(
            "wordListing",
            "select * from words where owner_id = ? order by updated_at desc",
            ownerId));
    result.put("wordsOwnerUpdatedCoveringSize", indexSize("tmp_words_owner_updated_covering"));
    jdbc.execute("drop index tmp_words_owner_updated_covering");
    return result;
  }

  private Map<String, Object> measureConcurrency() throws Exception {
    Map<String, Object> result = new LinkedHashMap<>();
    for (int workers : List.of(1, 5, 10, 20)) {
      result.put("workers" + workers, runConcurrentUsage(workers, false));
      result.put("workers" + workers + "SameAccount", runConcurrentUsage(workers, true));
    }
    HikariPoolMXBean pool = hikariPool();
    if (pool != null) {
      result.put("hikariActive", pool.getActiveConnections());
      result.put("hikariIdle", pool.getIdleConnections());
      result.put("hikariPending", pool.getThreadsAwaitingConnection());
      result.put("hikariTotal", pool.getTotalConnections());
    }
    return result;
  }

  private Map<String, Object> runConcurrentUsage(int workers, boolean sameAccount)
      throws Exception {
    int tasks = workers * 4;
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    List<Future<Long>> futures = new ArrayList<>();
    long started = System.nanoTime();
    try {
      for (int i = 0; i < tasks; i++) {
        int accountNo = sameAccount ? 3 : (i % 8) + 1;
        AccountPrincipal account =
            new AccountPrincipal(ordinaryOwner(accountNo), java.time.ZoneId.of("UTC"), true);
        futures.add(
            pool.submit(
                (Callable<Long>)
                    () -> {
                      long callStarted = System.nanoTime();
                      usageService.chargeReminders(
                          account, Map.of(LocalDate.parse("2026-12-20"), 1));
                      return System.nanoTime() - callStarted;
                    }));
      }
      long[] samples = new long[futures.size()];
      int failures = 0;
      for (int i = 0; i < futures.size(); i++) {
        try {
          samples[i] = futures.get(i).get(30, TimeUnit.SECONDS);
        } catch (Exception exception) {
          failures++;
          samples[i] = 0;
        }
      }
      Map<String, Object> result = latency("concurrentUsage", samples);
      result.put("throughputPerSec", tasks / ((System.nanoTime() - started) / 1_000_000_000.0));
      result.put("failures", failures);
      result.put("sameAccount", sameAccount);
      return result;
    } finally {
      pool.shutdownNow();
    }
  }

  private Map<String, Object> measureIdLoadCost(UUID ownerId) {
    long started = System.nanoTime();
    List<UUID> ids = transactions.execute(status -> words.findIdsByOwnerId(ownerId));
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("latencyMs", (System.nanoTime() - started) / 1_000_000.0);
    result.put("ids", ids == null ? 0 : ids.size());
    return result;
  }

  private Map<String, Object> timeCall(Runnable action) {
    sql().clear();
    long started = System.nanoTime();
    action.run();
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("latencyMs", (System.nanoTime() - started) / 1_000_000.0);
    result.put("sqlStatements", sql().statements().size());
    return result;
  }

  private void warmup(Runnable action) {
    for (int i = 0; i < WARMUP; i++) {
      action.run();
    }
  }

  private Map<String, Object> latency(String name, long[] samples) {
    LatencyStats stats = new LatencyStats(samples);
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("name", name);
    result.put("samples", stats.samples());
    result.put("p50Ms", stats.p50Ms());
    result.put("p95Ms", stats.p95Ms());
    result.put("p99Ms", stats.p99Ms());
    result.put("minMs", stats.minMs());
    result.put("maxMs", stats.maxMs());
    return result;
  }

  private Map<String, Object> environment() {
    Map<String, Object> env = new LinkedHashMap<>();
    env.put("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
    env.put("arch", System.getProperty("os.arch"));
    env.put("java", System.getProperty("java.version"));
    env.put("processors", Runtime.getRuntime().availableProcessors());
    env.put("maxHeapBytes", Runtime.getRuntime().maxMemory());
    env.put("postgres", POSTGRES.getDockerImageName());
    return env;
  }

  private AccountPrincipal principal(UUID id, boolean premium) {
    return new AccountPrincipal(id, java.time.ZoneId.of("UTC"), premium);
  }

  private String validDigestForPlan(UUID ownerId) {
    return jdbc.queryForObject(
        "select token_digest from sessions where owner_id = ? and expires_at > ? limit 1",
        String.class,
        ownerId,
        java.sql.Timestamp.from(FixedClockConfiguration.NOW));
  }

  private UUID ordinaryOwner(int accountNo) {
    return UUID.fromString("10000000-0000-4000-8000-" + String.format("%012x", accountNo));
  }

  private Statistics statistics() {
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    statistics.setStatisticsEnabled(true);
    return statistics;
  }

  private SqlStatementCapture sql() {
    return (SqlStatementCapture) dataSource;
  }

  private int countSql(String fragment) {
    return (int)
        sql().statements().stream()
            .map(SqlStatementCapture::normalize)
            .filter(statement -> statement.contains(fragment))
            .count();
  }

  private int approximateJsonSize(Object value) {
    try {
      return mapper.writeValueAsBytes(value).length;
    } catch (Exception exception) {
      return -1;
    }
  }

  private long indexSize(String index) {
    Long size = jdbc.queryForObject("select pg_relation_size(?)", Long.class, index);
    return size == null ? 0 : size;
  }

  private int totalReminders(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select coalesce(sum(reminder_count), 0) from usage_daily where owner_id = ?",
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private HikariPoolMXBean hikariPool() {
    DataSource current = dataSource;
    if (current instanceof SqlStatementCapture capture) {
      current = capture.getTargetDataSource();
    }
    if (current instanceof HikariDataSource hikari) {
      return hikari.getHikariPoolMXBean();
    }
    return null;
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
