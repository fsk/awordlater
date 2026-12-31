package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.FixedClockConfiguration;
import life.awordlater.account.service.SessionAccountLookup;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.usage.SqlStatementCapture;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.dto.request.WordRequest;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.WordService;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import({
  FixedClockConfiguration.class,
  SqlCaptureConfiguration.class,
  SessionLookupBenchmarkConfiguration.class
})
@org.springframework.test.context.ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.jpa.properties.hibernate.generate_statistics=true",
      "awordlater.payment.mock.enabled=true"
    })
class Phase43MeasurementPerf {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired JdbcTemplate jdbc;
  @Autowired ObjectMapper mapper;
  @Autowired WordService wordService;
  @Autowired WordRepository words;
  @Autowired PlanService planService;
  @Autowired UsageService usageService;
  @Autowired SessionAccountLookup sessions;
  @Autowired TwoQuerySessionLookup previousSessions;
  @Autowired TransactionTemplate transactions;
  @Autowired EntityManagerFactory entityManagerFactory;
  @Autowired DataSource dataSource;

  @Test
  void collectCorrectedMeasurements() throws Exception {
    DatasetGenerator generator = new DatasetGenerator(jdbc);
    ExplainCollector explains = new ExplainCollector(jdbc, mapper);
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("environment", BenchmarkEnvironment.capture(POSTGRES));
    report.put("implementationVariant", "phase-5-corrected-harness");
    report.put(
        "historicalStatus",
        "Phase 4.2 measurements are SUPERSEDED. Phase 4.3 session, listing warm-up, and ordinary-only replay numbers are SUPERSEDED.");
    List<Map<String, Object>> datasets = new ArrayList<>();
    List<String> limitations = new ArrayList<>();

    for (DatasetSpec spec : datasetsToRun()) {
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
                "performance.output", "docs/performance/results/phase-5-measurements.json"));
    Files.createDirectories(output.getParent());
    mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
    assertThat(datasets).isNotEmpty();
    assertThat(limitations).isEmpty();
  }

  private List<DatasetSpec> datasetsToRun() {
    if (BenchmarkIterations.fastMode()) {
      return List.of(DatasetSpec.SMALL, DatasetSpec.TEN_THOUSAND, DatasetSpec.HEAVY_PREMIUM);
    }
    return List.of(DatasetSpec.values());
  }

  private Map<String, Object> measureDataset(
      DatasetGenerator generator, ExplainCollector explains, DatasetSpec spec) {
    Map<String, Object> generated = generator.generate(spec);
    verifyRowCounts(spec, generated);
    BenchmarkAccounts selector = new BenchmarkAccounts(jdbc);
    FixtureState state = new FixtureState(jdbc);
    BenchmarkAccounts.FixtureAccount ordinary = selector.ordinary(spec, 1);
    BenchmarkAccounts.FixtureAccount listingAccount =
        spec.hasExtraPremiumDictionary() ? selector.extraPremium(spec) : ordinary;
    Map<String, Object> dataset = new LinkedHashMap<>(generated);
    dataset.put("ordinaryAccount", accountMeta(ordinary));
    dataset.put("listingAccount", accountMeta(listingAccount));
    dataset.put(
        "wordListingOrdinary",
        measureWordListing(selector.requireDictionarySize(ordinary, spec.wordsPerOrdinaryAccount)));
    if (spec.hasExtraPremiumDictionary() || spec.wordsPerOrdinaryAccount >= 1_000) {
      dataset.put("wordListingLargeDictionary", measureWordListing(listingAccount));
    }
    dataset.put("wordIdProjection", measureWordIds(listingAccount));
    dataset.put("sessionLookup", measureSessionLookup());
    dataset.put("usage", measureUsage(selector.firstPremiumOrdinary(spec), state));
    dataset.put("wordWrites", measureWordWrites(selector.firstPremiumOrdinary(spec), state));
    dataset.put("planCreation", measurePlanCreation(spec, selector, state));
    dataset.put("planReplay", measurePlanReplay(selector.firstPremiumOrdinary(spec), state));
    if (spec.hasExtraPremiumDictionary()) {
      dataset.put("planReplayHeavy", measurePlanReplay(selector.extraPremium(spec), state));
    }
    dataset.put("schedulingAllIds", measureIdLoadCost(listingAccount));
    dataset.put("executionPlans", collectPlans(explains, ordinary.id()));
    return dataset;
  }

  private Map<String, Object> measureWordListing(BenchmarkAccounts.FixtureAccount account) {
    int warmup = BenchmarkIterations.listingWarmup(account.dictionarySize());
    int samples = BenchmarkIterations.listingSamples(account.dictionarySize());
    Statistics statistics = statistics();
    Map<String, Object> result =
        RepeatedMeasurements.measure(
            "wordListing", warmup, samples, () -> wordService.list(account.principal()));
    sql().clear();
    statistics.clear();
    var response = wordService.list(account.principal());
    result.putAll(accountMeta(account));
    result.put("requestedOperation", "WordService.list");
    result.put("sql", SqlMetrics.capture(sql()));
    result.put("entityLoads", statistics.getEntityLoadCount());
    result.put("collectionLoads", statistics.getCollectionLoadCount());
    result.put("collectionFetches", statistics.getCollectionFetchCount());
    result.put("returnedWords", response.size());
    result.put("expectedWords", account.dictionarySize());
    result.put("serializedBytes", approximateJsonSize(response));
    result.put(
        "effectiveBatchSize",
        CollectionBatchSizeInspector.verifiedEffectiveBatchSize(entityManagerFactory));
    assertThat(response).hasSize(account.dictionarySize());
    return result;
  }

  private Map<String, Object> measureWordIds(BenchmarkAccounts.FixtureAccount account) {
    int warmup = BenchmarkIterations.warmup(BenchmarkIterations.Scenario.ID_PROJECTION);
    int samples = BenchmarkIterations.samples(BenchmarkIterations.Scenario.ID_PROJECTION);
    Statistics statistics = statistics();
    Map<String, Object> result =
        RepeatedMeasurements.measure(
            "wordIdProjection",
            warmup,
            samples,
            () ->
                transactions.executeWithoutResult(status -> words.findIdsByOwnerId(account.id())));
    statistics.clear();
    sql().clear();
    List<UUID> ids = transactions.execute(status -> words.findIdsByOwnerId(account.id()));
    result.putAll(accountMeta(account));
    result.put("returnedIds", ids == null ? 0 : ids.size());
    result.put(
        "entityLoads",
        statistics.getEntityStatistics("life.awordlater.word.entity.WordEntity").getLoadCount());
    result.put("collectionLoads", statistics.getCollectionLoadCount());
    result.put("sql", SqlMetrics.capture(sql()));
    assertThat(ids).hasSize(account.dictionarySize());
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
    Instant now = FixedClockConfiguration.NOW;
    TwoQuerySessionLookup previous = previousSessions;
    int warmup = BenchmarkIterations.warmup(BenchmarkIterations.Scenario.SESSION);
    int samples = BenchmarkIterations.samples(BenchmarkIterations.Scenario.SESSION);
    Map<String, Object> result = new LinkedHashMap<>();
    result.put(
        "currentValid",
        RepeatedMeasurements.measure(
            "sessionCurrentValid",
            warmup,
            samples,
            () -> sessions.findActiveByTokenDigest(validDigest, now)));
    result.put(
        "previousTwoQueryValid",
        RepeatedMeasurements.measure(
            "sessionPreviousValid",
            warmup,
            samples,
            () -> previous.findActiveByTokenDigest(validDigest, now)));
    result.put(
        "expired",
        RepeatedMeasurements.measure(
            "sessionExpired",
            warmup,
            samples,
            () -> sessions.findActiveByTokenDigest(expiredDigest, now)));
    result.put(
        "missing",
        RepeatedMeasurements.measure(
            "sessionMissing",
            warmup,
            samples,
            () -> sessions.findActiveByTokenDigest("b".repeat(64), now)));
    var current = sessions.findActiveByTokenDigest(validDigest, now);
    var legacy = previous.findActiveByTokenDigest(validDigest, now);
    assertThat(current).isEqualTo(legacy);
    assertThat(current).isPresent();
    assertThat(sessions.findActiveByTokenDigest(expiredDigest, now)).isEmpty();
    assertThat(previous.findActiveByTokenDigest(expiredDigest, now)).isEmpty();
    assertThat(sessions.findActiveByTokenDigest("b".repeat(64), now)).isEmpty();
    assertThat(previous.findActiveByTokenDigest("b".repeat(64), now)).isEmpty();
    UUID missingAccountId = UUID.fromString("10000000-0000-4000-8000-00000000aa01");
    String missingAccountDigest = "c".repeat(64);
    jdbc.update(
        """
        insert into accounts(
            id, email, password_hash, time_zone, created_at, updated_at, version)
        values (?, 'missing-account@example.org', 'benchmark-hash', 'UTC', ?, ?, 0)
        """,
        missingAccountId,
        java.sql.Timestamp.from(now),
        java.sql.Timestamp.from(now));
    jdbc.update(
        """
        insert into sessions(id, token_digest, owner_id, expires_at, created_at, updated_at)
        values (gen_random_uuid(), ?, ?, ?, ?, ?)
        """,
        missingAccountDigest,
        missingAccountId,
        java.sql.Timestamp.from(now.plusSeconds(60)),
        java.sql.Timestamp.from(now),
        java.sql.Timestamp.from(now));
    jdbc.update("delete from accounts where id = ?", missingAccountId);
    assertThat(sessions.findActiveByTokenDigest(missingAccountDigest, now)).isEmpty();
    assertThat(previous.findActiveByTokenDigest(missingAccountDigest, now)).isEmpty();
    sql().clear();
    sessions.findActiveByTokenDigest(validDigest, now);
    result.put("currentSql", SqlMetrics.capture(sql()));
    sql().clear();
    previous.findActiveByTokenDigest(validDigest, now);
    result.put("previousSql", SqlMetrics.capture(sql()));
    result.put("equivalentPrincipal", true);
    result.put("equivalentExpired", true);
    result.put("equivalentMissing", true);
    result.put("equivalentMissingAccount", true);
    result.put("previousTransactional", true);
    result.put("passwordHashExposed", false);
    return result;
  }

  private Map<String, Object> measureUsage(
      BenchmarkAccounts.FixtureAccount account, FixtureState state) {
    LocalDate day = LocalDate.parse("2026-12-26");
    List<FixtureState.UsageRow> snapshot = state.usage(account.id());
    int warmup = BenchmarkIterations.warmup(BenchmarkIterations.Scenario.USAGE);
    int samples = BenchmarkIterations.samples(BenchmarkIterations.Scenario.USAGE);
    Map<String, Object> result = new LinkedHashMap<>();
    result.putAll(accountMeta(account));
    result.put(
        "currentUsage",
        RepeatedMeasurements.measure(
            "currentUsage", warmup, samples, () -> usageService.currentUsage(account.principal())));
    jdbc.update("delete from usage_daily where owner_id = ? and usage_date = ?", account.id(), day);
    result.put(
        "initialInsert",
        measureOnceAfterWarmupCleanup(
            "usageInsert",
            () -> {
              jdbc.update(
                  "delete from usage_daily where owner_id = ? and usage_date = ?",
                  account.id(),
                  day);
              usageService.chargeReminders(account.principal(), Map.of(day, 1));
            },
            () -> usageService.chargeReminders(account.principal(), Map.of(day, 1)),
            () ->
                jdbc.update(
                    "delete from usage_daily where owner_id = ? and usage_date = ?",
                    account.id(),
                    day)));
    result.put(
        "existingUpdate",
        RepeatedMeasurements.measure(
            "usageUpdate",
            warmup,
            samples,
            () -> usageService.chargeReminders(account.principal(), Map.of(day, 1))));
    state.restoreUsage(account.id(), snapshot);
    return result;
  }

  private Map<String, Object> measureOnceAfterWarmupCleanup(
      String name,
      RepeatedMeasurements.TimedCall warmupCall,
      RepeatedMeasurements.TimedCall measured,
      Runnable cleanup) {
    int warmup = BenchmarkIterations.warmup(BenchmarkIterations.Scenario.USAGE);
    int samples = BenchmarkIterations.samples(BenchmarkIterations.Scenario.USAGE);
    for (int i = 0; i < warmup; i++) {
      ConcurrentWorkloadRunner.execute(
          () -> {
            warmupCall.run();
            return null;
          });
      cleanup.run();
    }
    List<RequestResult> results = new ArrayList<>();
    for (int i = 0; i < samples; i++) {
      cleanup.run();
      results.add(
          ConcurrentWorkloadRunner.execute(
              () -> {
                measured.run();
                return null;
              }));
    }
    WorkloadStats stats = new WorkloadStats(results, 1);
    if (stats.hasUnexpectedProblems() || stats.successful() != samples) {
      throw new IllegalStateException(name + " failed: " + stats.toReport());
    }
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("scenario", name);
    report.put("warmupCount", warmup);
    report.put("measuredSamples", samples);
    report.putAll(WorkloadStats.latencyReport(stats.successfulLatency()));
    return report;
  }

  private Map<String, Object> measureWordWrites(
      BenchmarkAccounts.FixtureAccount account, FixtureState state) {
    Set<UUID> originalWords = state.wordIds(account.id());
    List<FixtureState.UsageRow> usage = state.usage(account.id());
    int warmup = BenchmarkIterations.warmup(BenchmarkIterations.Scenario.WORD_WRITE);
    int samples = BenchmarkIterations.samples(BenchmarkIterations.Scenario.WORD_WRITE);
    Map<String, Object> result = new LinkedHashMap<>();
    result.putAll(accountMeta(account));
    result.put(
        "create",
        measureMutating(
            "wordCreate",
            warmup,
            samples,
            () ->
                wordService.add(
                    account.principal(),
                    new WordRequest(
                        "perf-create-" + UUID.randomUUID(), List.of("anlam"), null, "en")),
            () -> {
              state.restoreWords(account.id(), originalWords);
              state.restoreUsage(account.id(), usage);
            }));
    var created =
        wordService.add(
            account.principal(),
            new WordRequest("perf-edit", List.of("anlam"), List.of("syn"), "en"));
    result.put(
        "updateMeanings",
        RepeatedMeasurements.measure(
            "wordUpdateMeanings",
            warmup,
            samples,
            () ->
                wordService.edit(
                    account.principal(),
                    created.id(),
                    new WordRequest(
                        "perf-edit", List.of("yeni-" + UUID.randomUUID()), List.of("syn"), "en"))));
    result.put(
        "updateSynonyms",
        RepeatedMeasurements.measure(
            "wordUpdateSynonyms",
            warmup,
            samples,
            () ->
                wordService.edit(
                    account.principal(),
                    created.id(),
                    new WordRequest(
                        "perf-edit", List.of("yeni"), List.of("syn-" + UUID.randomUUID()), "en"))));
    result.put(
        "updateUnchangedCollections",
        RepeatedMeasurements.measure(
            "wordUpdateUnchanged",
            warmup,
            samples,
            () ->
                wordService.edit(
                    account.principal(),
                    created.id(),
                    new WordRequest("perf-edit", List.of("yeni"), List.of("syn-final"), "en"))));
    sql().clear();
    wordService.edit(
        account.principal(),
        created.id(),
        new WordRequest("perf-edit", List.of("yeni"), List.of("syn-final"), "en"));
    result.put("unchangedCollectionsSql", SqlMetrics.capture(sql()));
    result.put(
        "delete", measurePreparedDelete(account, state, originalWords, usage, warmup, samples));
    state.restoreWords(account.id(), originalWords);
    state.restoreUsage(account.id(), usage);
    return result;
  }

  private Map<String, Object> measurePreparedDelete(
      BenchmarkAccounts.FixtureAccount account,
      FixtureState state,
      Set<UUID> originalWords,
      List<FixtureState.UsageRow> usage,
      int warmup,
      int samples) {
    for (int i = 0; i < warmup; i++) {
      var word =
          wordService.add(
              account.principal(),
              new WordRequest(
                  "perf-delete-warm-" + UUID.randomUUID(), List.of("anlam"), null, "en"));
      wordService.remove(account.principal(), word.id());
      state.restoreWords(account.id(), originalWords);
      state.restoreUsage(account.id(), usage);
    }
    List<RequestResult> results = new ArrayList<>();
    for (int i = 0; i < samples; i++) {
      var word =
          wordService.add(
              account.principal(),
              new WordRequest("perf-delete-" + UUID.randomUUID(), List.of("anlam"), null, "en"));
      results.add(
          ConcurrentWorkloadRunner.execute(
              () -> {
                wordService.remove(account.principal(), word.id());
                return null;
              }));
      state.restoreWords(account.id(), originalWords);
      state.restoreUsage(account.id(), usage);
    }
    WorkloadStats stats = new WorkloadStats(results, 1);
    if (stats.hasUnexpectedProblems() || stats.successful() != samples) {
      throw new IllegalStateException("wordDelete failed: " + stats.toReport());
    }
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("scenario", "wordDelete");
    report.put("warmupCount", warmup);
    report.put("measuredSamples", samples);
    report.putAll(WorkloadStats.latencyReport(stats.successfulLatency()));
    return report;
  }

  private Map<String, Object> measureMutating(
      String name, int warmup, int samples, RepeatedMeasurements.TimedCall call, Runnable cleanup) {
    for (int i = 0; i < warmup; i++) {
      ConcurrentWorkloadRunner.execute(
          () -> {
            call.run();
            return null;
          });
      cleanup.run();
    }
    List<RequestResult> results = new ArrayList<>();
    for (int i = 0; i < samples; i++) {
      results.add(
          ConcurrentWorkloadRunner.execute(
              () -> {
                call.run();
                return null;
              }));
      cleanup.run();
    }
    WorkloadStats stats = new WorkloadStats(results, 1);
    if (stats.hasUnexpectedProblems() || stats.successful() != samples) {
      throw new IllegalStateException(name + " failed: " + stats.toReport());
    }
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("scenario", name);
    report.put("warmupCount", warmup);
    report.put("measuredSamples", samples);
    report.putAll(WorkloadStats.latencyReport(stats.successfulLatency()));
    return report;
  }

  private Map<String, Object> measurePlanCreation(
      DatasetSpec spec, BenchmarkAccounts selector, FixtureState state) {
    Map<String, Object> result = new LinkedHashMap<>();
    for (int dictionarySize : dictionarySizes(spec)) {
      BenchmarkAccounts.FixtureAccount account = selector.dictionary(spec, dictionarySize);
      selector.requireDictionarySize(account, dictionarySize);
      result.put("dictionary" + dictionarySize, measurePlanCreationFor(account, state));
    }
    return result;
  }

  private List<Integer> dictionarySizes(DatasetSpec spec) {
    List<Integer> sizes = new ArrayList<>();
    sizes.add(spec.wordsPerOrdinaryAccount);
    if (spec.hasExtraPremiumDictionary()) {
      sizes.add(spec.extraPremiumWords);
    }
    return sizes;
  }

  private Map<String, Object> measurePlanCreationFor(
      BenchmarkAccounts.FixtureAccount account, FixtureState state) {
    Set<UUID> originalPlans = state.planIds(account.id());
    List<FixtureState.UsageRow> usage = state.usage(account.id());
    int warmup = BenchmarkIterations.warmup(BenchmarkIterations.Scenario.PLAN_CREATE);
    int samples = BenchmarkIterations.samples(BenchmarkIterations.Scenario.PLAN_CREATE);
    Map<String, Object> result = new LinkedHashMap<>();
    result.putAll(accountMeta(account));
    for (int count : List.of(1, 5, 10, 100, 1440)) {
      if (!account.premium() && count > 10) {
        continue;
      }
      int minutes = Math.max(count, 12);
      Map<String, Object> sample =
          measureMutating(
              "planCreate" + count,
              warmup,
              samples,
              () ->
                  planService.createOrReplay(
                      account.principal(),
                      UUID.randomUUID(),
                      new PlanRequest(FixedClockConfiguration.PLAN_START, minutes, count)),
              () -> {
                state.restorePlans(account.id(), originalPlans);
                state.restoreUsage(account.id(), usage);
              });
      UUID clientPlanId = UUID.randomUUID();
      sql().clear();
      var events =
          planService.createOrReplay(
              account.principal(),
              clientPlanId,
              new PlanRequest(FixedClockConfiguration.PLAN_START, minutes, count));
      sample.put("requestedReminderCount", count);
      sample.put("persistedReminderCount", persistedReminderCount(account.id(), clientPlanId));
      sample.put("returnedEventCount", events.size());
      sample.put("persistedEventCount", state.eventCount(account.id(), clientPlanId));
      sample.put("sql", SqlMetrics.capture(sql()));
      sample.put("timedOperation", "PlanService.createOrReplay");
      assertThat(events).hasSize(count);
      assertThat(state.eventCount(account.id(), clientPlanId)).isEqualTo(count);
      state.restorePlans(account.id(), originalPlans);
      state.restoreUsage(account.id(), usage);
      result.put("count" + count, sample);
    }
    return result;
  }

  private Map<String, Object> measurePlanReplay(
      BenchmarkAccounts.FixtureAccount account, FixtureState state) {
    new BenchmarkAccounts(jdbc).requireDictionarySize(account, account.dictionarySize());
    Set<UUID> originalPlans = state.planIds(account.id());
    List<FixtureState.UsageRow> usage = state.usage(account.id());
    int warmup = BenchmarkIterations.warmup(BenchmarkIterations.Scenario.PLAN_REPLAY);
    int samples = BenchmarkIterations.samples(BenchmarkIterations.Scenario.PLAN_REPLAY);
    Map<String, Object> result = new LinkedHashMap<>();
    result.putAll(accountMeta(account));
    for (int count : List.of(1, 10, 100, 1440)) {
      int minutes = Math.max(count, 12);
      UUID clientPlanId = UUID.randomUUID();
      PlanRequest request = new PlanRequest(FixedClockConfiguration.PLAN_START, minutes, count);
      planService.createOrReplay(account.principal(), clientPlanId, request);
      int remindersBefore = state.reminderTotal(account.id());
      int plansBefore = state.planCount(account.id(), clientPlanId);
      Map<String, Object> sample =
          RepeatedMeasurements.measure(
              "planReplay" + count,
              warmup,
              samples,
              () -> planService.createOrReplay(account.principal(), clientPlanId, request));
      sql().clear();
      var events = planService.createOrReplay(account.principal(), clientPlanId, request);
      sample.put("requestedReminderCount", count);
      sample.put("returnedEventCount", events.size());
      sample.put("quotaUnchanged", state.reminderTotal(account.id()) == remindersBefore);
      sample.put("planCountUnchanged", state.planCount(account.id(), clientPlanId) == plansBefore);
      sample.put("sql", SqlMetrics.capture(sql()));
      sample.put("timedOperation", "PlanService.createOrReplay");
      sample.put("dictionarySize", account.dictionarySize());
      assertThat(events).hasSize(count);
      assertThat(events).extracting(event -> event.at()).isSorted();
      assertThat(state.reminderTotal(account.id())).isEqualTo(remindersBefore);
      assertThat(
              sql().statements().stream()
                  .map(SqlStatementCapture::normalize)
                  .noneMatch(statement -> statement.contains(" from words")))
          .isTrue();
      result.put("count" + count, sample);
    }
    state.restorePlans(account.id(), originalPlans);
    state.restoreUsage(account.id(), usage);
    return result;
  }

  private Map<String, Object> measureIdLoadCost(BenchmarkAccounts.FixtureAccount account) {
    int warmup = BenchmarkIterations.warmup(BenchmarkIterations.Scenario.SCHEDULING);
    int samples = BenchmarkIterations.samples(BenchmarkIterations.Scenario.SCHEDULING);
    Map<String, Object> result =
        RepeatedMeasurements.measure(
            "schedulingAllIds",
            warmup,
            samples,
            () ->
                transactions.executeWithoutResult(status -> words.findIdsByOwnerId(account.id())));
    result.putAll(accountMeta(account));
    result.put("ids", account.dictionarySize());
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
            "sessionByDigest",
            "select * from sessions where token_digest = ? and expires_at > ?",
            jdbc.queryForObject(
                "select token_digest from sessions where owner_id = ? and expires_at > ? limit 1",
                String.class,
                ownerId,
                java.sql.Timestamp.from(FixedClockConfiguration.NOW)),
            java.sql.Timestamp.from(FixedClockConfiguration.NOW)));
    plans.add(
        explains.explain("planEvents", "select * from plan_events where plan_id = ?", planId));
    plans.add(
        explains.explain("meanings", "select * from word_meanings where word_id = ?", wordId));
    return plans;
  }

  private void verifyRowCounts(DatasetSpec spec, Map<String, Object> generated) {
    assertThat(generated.get("accounts")).isEqualTo(spec.totalAccounts());
    assertThat(generated.get("words")).isEqualTo(spec.totalWords());
  }

  private Map<String, Object> accountMeta(BenchmarkAccounts.FixtureAccount account) {
    Map<String, Object> meta = new LinkedHashMap<>();
    meta.put("dataset", account.dataset());
    meta.put("accountType", account.accountType());
    meta.put("accountRole", account.role());
    meta.put("dictionarySize", account.dictionarySize());
    meta.put("timeZone", account.zone().getId());
    meta.put("premium", account.premium());
    return meta;
  }

  private int persistedReminderCount(UUID ownerId, UUID clientPlanId) {
    Integer count =
        jdbc.queryForObject(
            "select reminder_count from plans where owner_id = ? and client_plan_id = ?",
            Integer.class,
            ownerId,
            clientPlanId);
    return count == null ? 0 : count;
  }

  private Statistics statistics() {
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    statistics.setStatisticsEnabled(true);
    return statistics;
  }

  private SqlStatementCapture sql() {
    return (SqlStatementCapture) dataSource;
  }

  private int approximateJsonSize(Object value) {
    try {
      return mapper.writeValueAsBytes(value).length;
    } catch (Exception exception) {
      return -1;
    }
  }
}
