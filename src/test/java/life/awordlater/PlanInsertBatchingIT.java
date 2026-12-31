package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.SqlStatementCapture;
import life.awordlater.word.repository.WordRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import({FixedClockConfiguration.class, PlanInsertBatchingIT.SqlCaptureConfiguration.class})
@org.springframework.test.context.ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(
    properties = "awordlater.payment.mock.enabled=true")
class PlanInsertBatchingIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired PlanService planService;
  @Autowired AccountRepository accounts;
  @Autowired WordRepository words;
  @Autowired TransactionTemplate transactions;
  @Autowired DataSource dataSource;
  @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

  @Test
  void largePlanCreationBatchesEventInserts() {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
    QuotaFixtures.createWord(transactions, words, account.id());
    sql().clear();

    var events =
        planService.createOrReplay(
            account,
            UUID.randomUUID(),
            new PlanRequest(FixedClockConfiguration.PLAN_START, 100, 100));

    assertThat(events).hasSize(100);
    assertThat(sql().batchExecutions()).isPositive();
    assertThat(sql().batchedStatements()).isGreaterThanOrEqualTo(100);
    assertThat(sql().statements().size()).isLessThan(100);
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
          if (bean instanceof DataSource candidate && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(candidate);
          }
          return bean;
        }
      };
    }
  }
}
