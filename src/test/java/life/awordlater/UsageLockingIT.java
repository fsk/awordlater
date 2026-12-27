package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.SqlStatementCapture;
import life.awordlater.word.dto.request.WordRequest;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.WordService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import({FixedClockConfiguration.class, UsageLockingIT.SqlCaptureConfiguration.class})
class UsageLockingIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired WordService wordService;
  @Autowired PlanService planService;
  @Autowired AccountRepository accounts;
  @Autowired WordRepository words;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;

  @BeforeEach
  void clearCapturedSql() {
    sql().clear();
  }

  @Test
  void wordCreationLocksAccountOnce() {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    sql().clear();

    wordService.add(account, new WordRequest("Eventually", List.of("Sonunda"), null, null));

    assertThat(sql().accountLockCount()).isEqualTo(1);
  }

  @Test
  void multiDayPlanCreationLocksAccountOnce() {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    QuotaFixtures.createWord(transactions, words, account.id());
    sql().clear();

    planService.createOrReplay(
        account,
        UUID.randomUUID(),
        new PlanRequest(FixedClockConfiguration.MULTI_DAY_PLAN_START, 12, 6));

    Integer usageDays =
        jdbc.queryForObject(
            "select count(*) from usage_daily where owner_id = ?", Integer.class, account.id());
    assertThat(usageDays).isGreaterThanOrEqualTo(2);
    assertThat(sql().accountLockCount()).isEqualTo(1);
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
          if (bean instanceof DataSource dataSource && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(dataSource);
          }
          return bean;
        }
      };
    }
  }
}
