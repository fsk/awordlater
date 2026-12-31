package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import life.awordlater.usage.SqlStatementCapture;
import life.awordlater.word.service.VocabularyQueryService;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class ListingBatchTuningPerf {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void compareEffectiveBatchSizes() throws Exception {
    ObjectMapper mapper = new ObjectMapper();
    List<Map<String, Object>> variants = new ArrayList<>();
    for (int requested : batchSizes()) {
      try (ConfigurableApplicationContext context =
          IsolatedBenchmarkSupport.start(
              POSTGRES, "spring.jpa.properties.hibernate.default_batch_fetch_size=" + requested)) {
        variants.addAll(measureVariant(context, requested));
      }
    }
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("environment", BenchmarkEnvironment.capture(POSTGRES));
    report.put("implementationVariant", "isolated-default-batch-fetch-size");
    report.put("variants", variants);
    Path output =
        Path.of(
            System.getProperty(
                "performance.listing.output",
                "docs/performance/results/phase-5-listing-batch.json"));
    Files.createDirectories(output.getParent());
    mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
    assertThat(variants).isNotEmpty();
  }

  private List<Integer> batchSizes() {
    if (BenchmarkIterations.fastMode()) {
      return List.of(32, 128);
    }
    return List.of(16, 32, 64, 128);
  }

  private List<Map<String, Object>> measureVariant(
      ConfigurableApplicationContext context, int requested) {
    JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
    VocabularyQueryService vocabularyQueries = context.getBean(VocabularyQueryService.class);
    EntityManagerFactory entityManagerFactory = context.getBean(EntityManagerFactory.class);
    DataSource dataSource = context.getBean(DataSource.class);
    SqlStatementCapture sql = wrap(dataSource);
    int verified = CollectionBatchSizeInspector.verifiedEffectiveBatchSize(entityManagerFactory);
    if (verified != requested) {
      throw new IllegalStateException(
          "requested batch size " + requested + " but Hibernate reported " + verified);
    }
    List<Map<String, Object>> results = new ArrayList<>();
    for (DatasetCase datasetCase : datasetCases()) {
      new DatasetGenerator(jdbc).generate(datasetCase.spec);
      BenchmarkAccounts.FixtureAccount account =
          new BenchmarkAccounts(jdbc).dictionary(datasetCase.spec, datasetCase.dictionarySize);
      results.add(
          measureListing(
              vocabularyQueries, entityManagerFactory, sql, account, requested, verified));
    }
    return results;
  }

  private Map<String, Object> measureListing(
      VocabularyQueryService vocabularyQueries,
      EntityManagerFactory entityManagerFactory,
      SqlStatementCapture sql,
      BenchmarkAccounts.FixtureAccount account,
      int requested,
      int verified) {
    int warmup = BenchmarkIterations.listingWarmup(account.dictionarySize());
    int samples = BenchmarkIterations.listingSamples(account.dictionarySize());
    Map<String, Object> result =
        RepeatedMeasurements.measure(
            "listingBatch" + requested + "-" + account.dictionarySize(),
            warmup,
            samples,
            () -> vocabularyQueries.list(account.principal(), 50, 0));
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    statistics.setStatisticsEnabled(true);
    sql.clear();
    statistics.clear();
    var response = vocabularyQueries.list(account.principal(), 50, 0);
    int meaningQueries = count(sql, "word_senses");
    result.put("requestedBatchSize", requested);
    result.put("verifiedEffectiveBatchSize", verified);
    result.put("dataset", account.dataset());
    result.put("accountType", account.accountType());
    result.put("dictionarySize", account.dictionarySize());
    result.put("returnedWords", response.items().size());
    result.put("meaningQueries", meaningQueries);
    result.put("synonymQueries", count(sql, "word_lexical_relations"));
    result.put("entityLoads", statistics.getEntityLoadCount());
    result.put("collectionLoads", statistics.getCollectionLoadCount());
    result.put("sql", SqlMetrics.capture(sql));
    assertThat(response.items()).hasSize(Math.min(50, account.dictionarySize()));
    assertThat(verified).isEqualTo(requested);
    return result;
  }

  private List<DatasetCase> datasetCases() {
    if (BenchmarkIterations.fastMode()) {
      return List.of(
          new DatasetCase(DatasetSpec.SMALL, 100),
          new DatasetCase(DatasetSpec.HEAVY_PREMIUM, 100_000));
    }
    return List.of(
        new DatasetCase(DatasetSpec.SMALL, 100),
        new DatasetCase(DatasetSpec.LARGE, 1_000),
        new DatasetCase(DatasetSpec.TEN_THOUSAND, 10_000),
        new DatasetCase(DatasetSpec.HEAVY_PREMIUM, 100_000));
  }

  private static SqlStatementCapture wrap(DataSource dataSource) {
    if (dataSource instanceof SqlStatementCapture capture) {
      return capture;
    }
    throw new IllegalStateException("SQL capture was not installed");
  }

  private static int count(SqlStatementCapture sql, String fragment) {
    return (int)
        sql.statements().stream()
            .map(SqlStatementCapture::normalize)
            .filter(statement -> statement.contains(fragment))
            .count();
  }

  private record DatasetCase(DatasetSpec spec, int dictionarySize) {}
}
