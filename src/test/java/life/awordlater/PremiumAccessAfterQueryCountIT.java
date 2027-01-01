package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.usage.SqlStatementCapture;
import org.hibernate.Session;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
@Import(PremiumAccessAfterQueryCountIT.SqlCaptureConfiguration.class)
@TestPropertySource(
    properties = {
      "spring.jpa.properties.hibernate.generate_statistics=true",
      "awordlater.payment.mock.enabled=true"
    })
class PremiumAccessAfterQueryCountIT {

  private static final Logger LOG = LoggerFactory.getLogger(PremiumAccessAfterQueryCountIT.class);
  private static final Instant LOCKED_AT = Instant.parse("2026-01-10T12:00:00Z");

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired EntitlementService entitlements;
  @Autowired TransactionTemplate transactions;
  @Autowired EntityManager entityManager;
  @Autowired DataSource dataSource;
  @Autowired JdbcTemplate jdbc;

  @Test
  void premiumAccessAfterQueryCountStaysBoundedAsHistoryGrows() {
    for (int history : List.of(1, 5, 10, 50, 100)) {
      UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
      Instant laterStart = LOCKED_AT.plusSeconds(3600);
      for (int i = 0; i < history; i++) {
        UUID subscriptionId =
            SubscriptionPersistenceSupport.insertMonthly(
                jdbc, ownerId, "EXPIRED", "pa-" + history + "-" + i + "-" + ownerId);
        Instant start = i == history - 1 ? laterStart : LOCKED_AT.minusSeconds(86400L * (i + 2));
        SubscriptionPersistenceSupport.insertPaidCoverage(
            jdbc,
            ownerId,
            subscriptionId,
            SubscriptionPlan.MONTHLY,
            start,
            start.plusSeconds(86400 * 20));
      }
      Measurement measurement = measure(ownerId);
      LOG.info(
          "MEASURE premiumAccessAfter history={} prepared={} statements={} subscriptionLoads={} nanos={} unlocked={}",
          history,
          measurement.prepared(),
          measurement.statements(),
          measurement.subscriptionLoads(),
          measurement.nanos(),
          measurement.unlocked());
      assertThat(measurement.unlocked()).isTrue();
      assertThat(measurement.prepared()).isLessThanOrEqualTo(6);
      assertThat(measurement.subscriptionLoads()).isLessThanOrEqualTo(1);
    }
  }

  private Measurement measure(UUID ownerId) {
    return transactions.execute(
        status -> {
          Statistics statistics =
              entityManager.unwrap(Session.class).getSessionFactory().getStatistics();
          statistics.clear();
          sql().clear();
          entityManager.clear();
          long started = System.nanoTime();
          boolean unlocked = entitlements.premiumAccessAfter(ownerId, LOCKED_AT);
          long nanos = System.nanoTime() - started;
          return new Measurement(
              sql().preparedStatements(),
              sql().statements().size(),
              statistics
                  .getEntityStatistics(
                      life.awordlater.subscription.entity.SubscriptionEntity.class.getName())
                  .getLoadCount(),
              nanos,
              unlocked);
        });
  }

  private SqlStatementCapture sql() {
    return (SqlStatementCapture) dataSource;
  }

  private record Measurement(
      int prepared, int statements, long subscriptionLoads, long nanos, boolean unlocked) {}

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
