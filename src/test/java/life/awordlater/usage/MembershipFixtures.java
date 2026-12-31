package life.awordlater.usage;

import java.time.Instant;
import java.util.UUID;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.model.SubscriptionPlan;
import org.springframework.jdbc.core.JdbcTemplate;

public final class MembershipFixtures {

  static final Instant COVERAGE_START = Instant.parse("2020-01-01T00:00:00Z");
  static final Instant COVERAGE_END = Instant.parse("2030-01-01T00:00:00Z");

  private MembershipFixtures() {}

  public static void grantMonthlyPremium(JdbcTemplate jdbc, UUID ownerId) {
    UUID subscriptionId =
        SubscriptionPersistenceSupport.insertMonthly(jdbc, ownerId, "ACTIVE", "ps-prem-" + ownerId);
    jdbc.update(
        """
        update subscriptions
        set started_at = ?, expires_at = ?, current_period_start = ?, billing_anchor_at = ?
        where id = ?
        """,
        java.sql.Timestamp.from(COVERAGE_START),
        java.sql.Timestamp.from(COVERAGE_END),
        java.sql.Timestamp.from(COVERAGE_START),
        java.sql.Timestamp.from(COVERAGE_START),
        subscriptionId);
    SubscriptionPersistenceSupport.insertPaidCoverage(
        jdbc, ownerId, subscriptionId, SubscriptionPlan.MONTHLY, COVERAGE_START, COVERAGE_END);
  }
}
