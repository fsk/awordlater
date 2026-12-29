package life.awordlater.performance;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import life.awordlater.plan.dto.request.PlanRequest;
import org.springframework.jdbc.core.JdbcTemplate;

final class ReplayFixtures {

  private ReplayFixtures() {}

  static PreparedReplay load(JdbcTemplate jdbc, UUID ownerId, UUID clientPlanId) {
    Map<String, Object> row =
        jdbc.queryForMap(
            """
            select start_at, minutes, reminder_count
            from plans
            where owner_id = ? and client_plan_id = ?
            """,
            ownerId,
            clientPlanId);
    Instant start = ((java.sql.Timestamp) row.get("start_at")).toInstant();
    int minutes = ((Number) row.get("minutes")).intValue();
    int count = ((Number) row.get("reminder_count")).intValue();
    return new PreparedReplay(clientPlanId, new PlanRequest(start, minutes, count), count);
  }

  static Map<UUID, PreparedReplay> loadForAccounts(
      JdbcTemplate jdbc, Iterable<BenchmarkAccounts.FixtureAccount> accounts) {
    Map<UUID, PreparedReplay> fixtures = new LinkedHashMap<>();
    for (BenchmarkAccounts.FixtureAccount account : accounts) {
      int accountNo = accountNo(account.id());
      fixtures.put(
          account.id(), load(jdbc, account.id(), FixtureIds.seededClientPlanId(accountNo)));
    }
    return fixtures;
  }

  private static int accountNo(UUID ownerId) {
    String hex = ownerId.toString().substring(24);
    return Integer.parseInt(hex, 16);
  }

  record PreparedReplay(UUID clientPlanId, PlanRequest request, int reminderCount) {}
}
