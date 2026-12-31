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
import life.awordlater.word.VocabularyFixtures;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.VocabularyService;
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

  @Autowired VocabularyService vocabularyService;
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

    vocabularyService.add(account, VocabularyFixtures.word("Eventually", "Sonunda"));

    assertAccountLocking(1, 1);
  }

  @Test
  void singleDayPlanCreationLocksAccountOnce() {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    QuotaFixtures.createWord(transactions, words, account.id());
    sql().clear();

    planService.createOrReplay(
        account, UUID.randomUUID(), new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 2));

    assertThat(usageDayCount(account.id())).isEqualTo(1);
    assertAccountLocking(1, 1);
    assertWordIdProjection();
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

    assertThat(usageDayCount(account.id())).isGreaterThanOrEqualTo(2);
    assertAccountLocking(1, 1);
    assertWordIdProjection();
  }

  @Test
  void existingPlanReplayLocksAccountOnceWithoutWordLookup() {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    QuotaFixtures.createWord(transactions, words, account.id());
    UUID clientPlanId = UUID.randomUUID();
    PlanRequest request = new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 2);
    planService.createOrReplay(account, clientPlanId, request);
    sql().clear();

    planService.createOrReplay(account, clientPlanId, request);

    assertAccountLocking(1, 1);
    assertThat(sql().statements().stream().map(SqlStatementCapture::normalize))
        .noneMatch(statement -> statement.contains(" from words "));
  }

  private void assertAccountLocking(long writeLocks, long accountSelects) {
    assertThat(sql().accountWriteLockCount()).isEqualTo(writeLocks);
    assertThat(sql().accountReadLockCount()).isZero();
    assertThat(sql().accountSelectCount()).isEqualTo(accountSelects);
    assertThat(sql().accountWriteLockStatements()).hasSize((int) writeLocks);
  }

  private void assertWordIdProjection() {
    List<String> wordSelects =
        sql().statements().stream()
            .map(SqlStatementCapture::normalize)
            .filter(
                statement -> statement.startsWith("select ") && statement.contains(" from words "))
            .toList();
    List<String> idProjections =
        wordSelects.stream().filter(statement -> statement.startsWith("select we1_0.id ")).toList();
    assertThat(idProjections).hasSize(1);
    String selectClause = idProjections.getFirst().split(" from ")[0];
    assertThat(selectClause).contains(".id");
    assertThat(selectClause).doesNotContain("created_at");
    assertThat(selectClause).doesNotContain("synonyms_specified");
    assertThat(selectClause).doesNotContain(",");
    assertThat(sql().statements().stream().map(SqlStatementCapture::normalize))
        .noneMatch(
            statement ->
                statement.contains(" from word_senses ")
                    || statement.contains(" from word_lexical_relations "));
  }

  private int usageDayCount(UUID ownerId) {
    Integer usageDays =
        jdbc.queryForObject(
            "select count(*) from usage_daily where owner_id = ?", Integer.class, ownerId);
    return usageDays == null ? 0 : usageDays;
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
