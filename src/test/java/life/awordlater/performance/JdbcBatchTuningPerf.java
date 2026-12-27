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
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.SqlStatementCapture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import({FixedClockConfiguration.class, JdbcBatchTuningPerf.SqlCaptureConfiguration.class})
class JdbcBatchTuningPerf {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired JdbcTemplate jdbc;
  @Autowired PlanService planService;
  @Autowired ObjectMapper mapper;
  @Autowired DataSource dataSource;
  @Autowired Environment environment;

  @Test
  void measurePlanEventInserts() throws Exception {
    new DatasetGenerator(jdbc).generate(DatasetSpec.SMALL);
    AccountPrincipal premium =
        new AccountPrincipal(
            UUID.fromString("10000000-0000-4000-8000-000000000001"), ZoneId.of("UTC"), true);
    SqlStatementCapture sql = (SqlStatementCapture) dataSource;
    sql.clear();
    long started = System.nanoTime();
    var events =
        planService.createOrReplay(
            premium,
            UUID.randomUUID(),
            new PlanRequest(FixedClockConfiguration.PLAN_START, 1440, 1440));
    Map<String, Object> result = new LinkedHashMap<>();
    result.put(
        "batchSize",
        environment.getProperty("spring.jpa.properties.hibernate.jdbc.batch_size", "none"));
    result.put(
        "orderInserts",
        environment.getProperty("spring.jpa.properties.hibernate.order_inserts", "false"));
    result.put("latencyMs", (System.nanoTime() - started) / 1_000_000.0);
    result.put("events", events.size());
    result.put("preparedStatements", sql.statements().size());
    result.put("executions", sql.executions());
    result.put("batchExecutions", sql.batchExecutions());
    result.put("batchedStatements", sql.batchedStatements());
    Path output =
        Path.of(
            System.getProperty(
                "performance.jdbc.output", "docs/performance/results/phase-4-2-jdbc-batch.json"));
    Files.createDirectories(output.getParent());
    mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), result);
    assertThat(events).hasSize(1440);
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
