package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class SubscriptionLifecycleMigrationIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void upgradesValidVersionThirteenRowsAndBackfillsBillingAnchor() throws Exception {
    flyway("13").migrate();
    UUID ownerId = UUID.randomUUID();
    UUID subscriptionId = UUID.randomUUID();
    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          insert into accounts(
              id, email, password_hash, time_zone, premium, created_at, updated_at, version)
          values (
              '%s', 'v13@example.org', 'hash', 'UTC', true,
              timestamptz '2026-01-01 00:00:00+00', timestamptz '2026-01-01 00:00:00+00', 0)
          """
              .formatted(ownerId));
      statement.executeUpdate(
          """
          insert into subscriptions(
              id, owner_id, plan, status, provider, provider_subscription_id,
              started_at, expires_at, auto_renew_enabled, created_at, updated_at, version)
          values (
              '%s', '%s', 'MONTHLY', 'ACTIVE', 'MOCK', 'v13-sub',
              timestamptz '2026-01-01 12:00:00+00', timestamptz '2026-02-01 12:00:00+00',
              true, timestamptz '2026-01-01 12:00:00+00', timestamptz '2026-01-01 12:00:00+00', 0)
          """
              .formatted(subscriptionId, ownerId));
    }

    Flyway latest = flyway(null);
    latest.migrate();
    latest.validate();
    assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("18");
    assertThat(latest.info().pending()).isEmpty();

    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      try (ResultSet row =
          statement.executeQuery(
              "select billing_anchor_at, started_at, status from subscriptions where id = '"
                  + subscriptionId
                  + "'")) {
        assertThat(row.next()).isTrue();
        assertThat(row.getTimestamp("billing_anchor_at")).isEqualTo(row.getTimestamp("started_at"));
        assertThat(row.getString("status")).isEqualTo("ACTIVE");
      }
      try (ResultSet premiumColumn =
          statement.executeQuery(
              """
              select count(*) from information_schema.columns
              where table_schema = 'public' and table_name = 'accounts' and column_name = 'premium'
              """)) {
        assertThat(premiumColumn.next()).isTrue();
        assertThat(premiumColumn.getInt(1)).isZero();
      }
      try (ResultSet account =
          statement.executeQuery("select email from accounts where id = '" + ownerId + "'")) {
        assertThat(account.next()).isTrue();
        assertThat(account.getString(1)).isEqualTo("v13@example.org");
      }
    }
  }

  private Flyway flyway(String target) {
    var configuration =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration");
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }
}
