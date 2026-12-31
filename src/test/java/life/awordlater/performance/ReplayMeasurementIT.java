package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.FixedClockConfiguration;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.usage.SqlStatementCapture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import({FixedClockConfiguration.class, SqlCaptureConfiguration.class})
@org.springframework.test.context.ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(
    properties = "awordlater.payment.mock.enabled=true")
class ReplayMeasurementIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired JdbcTemplate jdbc;
  @Autowired PlanService planService;
  @Autowired DataSource dataSource;

  @Test
  void replayUsesPreparedRequestWithoutFixtureSqlOrQuotaCharge() {
    new DatasetGenerator(jdbc).generate(DatasetSpec.SMALL);
    BenchmarkAccounts.FixtureAccount account =
        new BenchmarkAccounts(jdbc).firstPremiumOrdinary(DatasetSpec.SMALL);
    UUID clientPlanId = FixtureIds.seededClientPlanId(5);
    ReplayFixtures.PreparedReplay prepared = ReplayFixtures.load(jdbc, account.id(), clientPlanId);
    FixtureState state = new FixtureState(jdbc);
    int remindersBefore = state.reminderTotal(account.id());
    int plansBefore = state.planCount(account.id(), clientPlanId);
    SqlStatementCapture sql = (SqlStatementCapture) dataSource;
    sql.clear();

    PlanRequest request = prepared.request();
    var events = planService.createOrReplay(account.principal(), clientPlanId, request);

    assertThat(events).hasSize(prepared.reminderCount());
    assertThat(state.planCount(account.id(), clientPlanId)).isEqualTo(plansBefore);
    assertThat(state.reminderTotal(account.id())).isEqualTo(remindersBefore);
    assertThat(
            sql.statements().stream()
                .map(SqlStatementCapture::normalize)
                .noneMatch(statement -> statement.contains(" from words")))
        .isTrue();
    assertThat(
            sql.statements().stream()
                .map(SqlStatementCapture::normalize)
                .noneMatch(
                    statement ->
                        statement.contains("select start_at")
                            || statement.contains("select minutes")
                            || statement.contains("select reminder_count")))
        .isTrue();
  }
}
