package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import javax.sql.DataSource;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.ai.cache.SharedDictionaryCache;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.service.SharedDictionaryService;
import life.awordlater.usage.MembershipFixtures;
import life.awordlater.usage.SqlStatementCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@ActiveProfiles("test")
@Import(AiCacheSqlMeasurementIT.SqlCaptureConfiguration.class)
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class AiCacheSqlMeasurementIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;
  @Autowired SharedDictionaryCache cache;
  @Autowired SharedDictionaryService dictionary;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    http = new AiHttpSupport(rest, mapper, jdbc, port);
    cache.invalidateAll();
    sql().clear();
  }

  @Test
  void cacheHitStillRunsFreshnessSqlAndDoesNotLoadCollections() throws Exception {
    AiHttpSupport.Account owner = premium();
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        owner.token(),
        HttpStatus.OK);
    sql().clear();
    JsonNode hit =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("abandon"),
            owner.token(),
            HttpStatus.OK);
    assertThat(hit.get("status").asText()).isEqualTo("COMPLETED");
    List<String> statements =
        sql().statements().stream().map(SqlStatementCapture::normalize).toList();
    long freshness = statements.stream().filter(sql -> sql.contains("content_revision")).count();
    long meanings =
        statements.stream().filter(sql -> sql.contains("shared_dictionary_meanings")).count();
    System.out.println("ai.cacheHit.prepared=" + sql().preparedStatements());
    System.out.println("ai.cacheHit.freshness=" + freshness);
    System.out.println("ai.cacheHit.meanings=" + meanings);
    assertThat(freshness).isGreaterThanOrEqualTo(1);
    assertThat(meanings).isZero();
  }

  @Test
  void dictionaryHitAfterCacheMissLoadsApprovedContent() throws Exception {
    AiHttpSupport.Account owner = premium();
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        owner.token(),
        HttpStatus.OK);
    cache.invalidateAll();
    sql().clear();
    dictionary.lookup(new DictionaryKey("abandon", "en", "tr"));
    List<String> statements =
        sql().statements().stream().map(SqlStatementCapture::normalize).toList();
    System.out.println("ai.dictionaryHit.prepared=" + sql().preparedStatements());
    assertThat(statements.stream().anyMatch(sql -> sql.contains("shared_dictionary_meanings")))
        .isTrue();
  }

  @Test
  void dictionaryMissAndGenerationAreMeasuredSeparately() throws Exception {
    AiHttpSupport.Account owner = premium();
    sql().clear();
    assertThat(dictionary.lookup(new DictionaryKey("missingword", "en", "tr"))).isEmpty();
    System.out.println("ai.dictionaryMiss.prepared=" + sql().preparedStatements());
    sql().clear();
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        owner.token(),
        HttpStatus.OK);
    System.out.println("ai.generation.prepared=" + sql().preparedStatements());
    assertThat(sql().preparedStatements()).isGreaterThan(0);
  }

  private AiHttpSupport.Account premium() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    return owner;
  }

  private SqlStatementCapture sql() {
    return (SqlStatementCapture) dataSource;
  }

  @TestConfiguration
  static class SqlCaptureConfiguration {
    @Bean
    static BeanPostProcessor sqlCaptureProcessor() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (bean instanceof DataSource captured && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(captured);
          }
          return bean;
        }
      };
    }
  }
}
