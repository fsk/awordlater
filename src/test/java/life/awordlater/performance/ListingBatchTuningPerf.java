package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.FixedClockConfiguration;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.SqlStatementCapture;
import life.awordlater.word.service.WordService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import({FixedClockConfiguration.class, ListingBatchTuningPerf.SqlCaptureConfiguration.class})
class ListingBatchTuningPerf {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired JdbcTemplate jdbc;
  @Autowired WordService wordService;
  @Autowired ObjectMapper mapper;
  @Autowired DataSource dataSource;

  @Test
  void measureHeavyDictionaryListing() throws Exception {
    new DatasetGenerator(jdbc).generate(DatasetSpec.HEAVY_PREMIUM);
    AccountPrincipal heavy =
        new AccountPrincipal(
            UUID.fromString("10000000-0000-4000-8000-00000000ffff"), ZoneId.of("UTC"), true);
    for (int i = 0; i < 2; i++) {
      wordService.list(heavy);
    }
    SqlStatementCapture sql = (SqlStatementCapture) dataSource;
    long[] samples = new long[5];
    int sqlCount = 0;
    int meaningQueries = 0;
    int returned = 0;
    for (int i = 0; i < samples.length; i++) {
      sql.clear();
      long started = System.nanoTime();
      var response = wordService.list(heavy);
      samples[i] = System.nanoTime() - started;
      sqlCount = sql.statements().size();
      meaningQueries =
          (int)
              sql.statements().stream()
                  .map(SqlStatementCapture::normalize)
                  .filter(statement -> statement.contains("word_meanings"))
                  .count();
      returned = response.size();
    }
    java.util.Arrays.sort(samples);
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("batchSize", System.getProperty("performance.batchSize", "128"));
    result.put("samples", samples.length);
    result.put("p50Ms", samples[samples.length / 2] / 1_000_000.0);
    result.put("minMs", samples[0] / 1_000_000.0);
    result.put("maxMs", samples[samples.length - 1] / 1_000_000.0);
    result.put("sqlStatements", sqlCount);
    result.put("meaningQueries", meaningQueries);
    result.put("returnedWords", returned);
    result.put("projectionCandidate", measureProjectionCandidate(heavy.id()));
    Path output =
        Path.of(
            System.getProperty(
                "performance.listing.output",
                "docs/performance/results/phase-4-2-listing-batch-"
                    + System.getProperty("performance.batchSize", "128")
                    + ".json"));
    Files.createDirectories(output.getParent());
    mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), result);
    assertThat(returned).isEqualTo(100_000);
  }

  private Map<String, Object> measureProjectionCandidate(java.util.UUID ownerId) {
    for (int i = 0; i < 2; i++) {
      loadProjection(ownerId);
    }
    long[] samples = new long[5];
    int words = 0;
    for (int i = 0; i < samples.length; i++) {
      long started = System.nanoTime();
      words = loadProjection(ownerId);
      samples[i] = System.nanoTime() - started;
    }
    java.util.Arrays.sort(samples);
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("samples", samples.length);
    result.put("p50Ms", samples[samples.length / 2] / 1_000_000.0);
    result.put("minMs", samples[0] / 1_000_000.0);
    result.put("maxMs", samples[samples.length - 1] / 1_000_000.0);
    result.put("returnedWords", words);
    result.put("sqlStatements", 3);
    return result;
  }

  private int loadProjection(java.util.UUID ownerId) {
    var words =
        jdbc.query(
            """
            select id, word, language, synonyms_specified
            from words
            where owner_id = ?
            order by updated_at desc
            """,
            (rs, rowNum) -> rs.getObject("id", java.util.UUID.class),
            ownerId);
    jdbc.query(
        """
        select m.word_id, m.position, m.meaning
        from word_meanings m
        join words w on w.id = m.word_id
        where w.owner_id = ?
        order by m.word_id, m.position
        """,
        rs -> {},
        ownerId);
    jdbc.query(
        """
        select s.word_id, s.position, s.synonym
        from word_synonyms s
        join words w on w.id = s.word_id
        where w.owner_id = ?
        order by s.word_id, s.position
        """,
        rs -> {},
        ownerId);
    return words.size();
  }

  @TestConfiguration
  static class SqlCaptureConfiguration {
    @Bean
    static BeanPostProcessor sqlCaptureProcessor() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (bean instanceof DataSource candidate && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(candidate);
          }
          return bean;
        }
      };
    }
  }
}
