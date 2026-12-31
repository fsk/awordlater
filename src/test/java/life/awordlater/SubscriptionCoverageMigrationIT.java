package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class SubscriptionCoverageMigrationIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void upgradesVersionFifteenRowsWithoutFabricatingUninferableRenewalCoverage() throws Exception {
    Flyway toFifteen =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration")
            .target("15")
            .load();
    toFifteen.migrate();

    UUID owner = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    UUID monthly = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    UUID yearly = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    UUID lifetime = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          insert into accounts(
              id, email, password_hash, time_zone, premium, created_at, updated_at, version)
          values
            ('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', 'cov@example.org', 'hash', 'UTC', false,
             timestamptz '2026-01-01 00:00:00+00', timestamptz '2026-01-01 00:00:00+00', 0),
            ('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaab', 'year@example.org', 'hash', 'UTC', false,
             timestamptz '2026-01-01 00:00:00+00', timestamptz '2026-01-01 00:00:00+00', 0),
            ('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaac', 'life@example.org', 'hash', 'UTC', false,
             timestamptz '2026-01-01 00:00:00+00', timestamptz '2026-01-01 00:00:00+00', 0)
          """);
      insertSubscription(
          statement,
          monthly,
          owner,
          "MONTHLY",
          "ACTIVE",
          "ps-month",
          "2026-01-01 00:00:00+00",
          "2026-02-01 00:00:00+00",
          true,
          null,
          null);
      insertSubscription(
          statement,
          yearly,
          UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaab"),
          "YEARLY",
          "ACTIVE",
          "ps-year",
          "2026-01-01 00:00:00+00",
          "2027-01-01 00:00:00+00",
          false,
          "MONTHLY",
          "2027-01-01 00:00:00+00");
      insertSubscription(
          statement,
          lifetime,
          UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaac"),
          "LIFETIME",
          "ACTIVE",
          "ps-life",
          "2026-01-01 00:00:00+00",
          null,
          false,
          null,
          null);
      statement.executeUpdate(
          """
          insert into subscription_transactions(
              id, owner_id, subscription_id, provider, provider_event_id, provider_transaction_id,
              event_fingerprint, event_origin, event_type, status, amount, currency,
              occurred_at, recorded_at)
          values
            ('11111111-1111-1111-1111-111111111111',
             'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
             'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
             'MOCK', 'pe-month', 'pt-month',
             'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
             'PROVIDER', 'PURCHASE_SUCCEEDED', 'APPLIED', 9.9900, 'USD',
             timestamptz '2026-01-01 00:00:00+00', timestamptz '2026-01-01 00:00:00+00'),
            ('11111111-1111-1111-1111-111111111112',
             'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
             'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
             'MOCK', 'rn-month', 'rt-month',
             'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',
             'PROVIDER', 'RENEWAL_SUCCEEDED', 'APPLIED', 9.9900, 'USD',
             timestamptz '2026-01-30 00:00:00+00', timestamptz '2026-01-30 00:00:00+00'),
            ('11111111-1111-1111-1111-111111111113',
             'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
             'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
             'MOCK', 'rf-month', 'rft-month',
             'cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc',
             'PROVIDER', 'REFUND_PARTIAL', 'APPLIED', 1.0000, 'USD',
             timestamptz '2026-01-10 00:00:00+00', timestamptz '2026-01-10 00:00:00+00')
          """);
      statement.executeUpdate(
          """
          update subscription_transactions
          set original_transaction_id = '11111111-1111-1111-1111-111111111111',
              original_provider_transaction_id = 'pt-month'
          where id = '11111111-1111-1111-1111-111111111113'
          """);
      statement.executeUpdate(
          """
          insert into subscription_purchase_requests(
              id, owner_id, request_id, plan, status, provider, request_fingerprint,
              created_at, updated_at, version)
          values
            ('22222222-2222-2222-2222-222222222221',
             'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
             'failed-req', 'MONTHLY', 'FAILED', 'MOCK',
             'dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd',
             timestamptz '2026-01-01 00:00:00+00', timestamptz '2026-01-01 00:00:00+00', 0),
            ('22222222-2222-2222-2222-222222222222',
             'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaab',
             'charged-req', 'YEARLY', 'CHARGED', 'MOCK',
             'eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee',
             timestamptz '2026-01-01 00:00:00+00', timestamptz '2026-01-01 00:00:00+00', 0)
          """);
    }

    Flyway toSixteen =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration")
            .target("16")
            .load();
    toSixteen.migrate();
    toSixteen.validate();
    assertThat(toSixteen.info().current().getVersion().getVersion()).isEqualTo("16");

    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      try (ResultSet purchase =
          statement.executeQuery(
              """
              select coverage_start_at is null as missing
              from subscription_transactions
              where provider_transaction_id = 'pt-month'
              """)) {
        assertThat(purchase.next()).isTrue();
        assertThat(purchase.getBoolean("missing")).isTrue();
      }
      try (ResultSet renewal =
          statement.executeQuery(
              """
              select coverage_start_at is null as missing
              from subscription_transactions
              where provider_transaction_id = 'rt-month'
              """)) {
        assertThat(renewal.next()).isTrue();
        assertThat(renewal.getBoolean("missing")).isTrue();
      }
      try (ResultSet pending =
          statement.executeQuery(
              """
              select pending_plan_confirmed from subscriptions
              where id = 'cccccccc-cccc-cccc-cccc-cccccccccccc'
              """)) {
        assertThat(pending.next()).isTrue();
        assertThat(pending.getBoolean("pending_plan_confirmed")).isFalse();
      }
      try (ResultSet attempts =
          statement.executeQuery(
              "select count(*) from subscription_purchase_requests where attempt_id is null")) {
        assertThat(attempts.next()).isTrue();
        assertThat(attempts.getInt(1)).isZero();
      }
    }

    Flyway latest =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration")
            .load();
    assertThatThrownBy(latest::migrate)
        .isInstanceOf(FlywayException.class)
        .hasMessageContaining("V17 cannot reconstruct coverage");
    assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("16");
  }

  @Test
  void upgradesCompleteCoverageAndDropsObsoleteGapColumns() throws Exception {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17")) {
      postgres.start();
      Flyway toSixteen =
          Flyway.configure()
              .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
              .locations("classpath:db/migration")
              .target("16")
              .load();
      toSixteen.migrate();
      try (Connection connection = postgres.createConnection("");
          Statement statement = connection.createStatement()) {
        statement.executeUpdate(
            """
            insert into accounts(
                id, email, password_hash, time_zone, premium, created_at, updated_at, version)
            values (
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', 'ok@example.org', 'hash', 'UTC', false,
                timestamptz '2026-01-01 00:00:00+00', timestamptz '2026-01-01 00:00:00+00', 0)
            """);
        insertSubscription(
            statement,
            UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"),
            UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"),
            "MONTHLY",
            "ACTIVE",
            "ps-ok",
            "2026-01-01 00:00:00+00",
            "2026-02-01 00:00:00+00",
            true,
            null,
            null);
        statement.executeUpdate(
            """
            insert into subscription_transactions(
                id, owner_id, subscription_id, provider, provider_event_id, provider_transaction_id,
                event_fingerprint, event_origin, event_type, status, amount, currency,
                occurred_at, recorded_at, coverage_start_at, coverage_end_at, purchased_plan,
                provider_subscription_id)
            values (
                '11111111-1111-1111-1111-111111111111',
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                'MOCK', 'pe-ok', 'pt-ok',
                'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
                'PROVIDER', 'PURCHASE_SUCCEEDED', 'APPLIED', 9.9900, 'USD',
                timestamptz '2026-01-01 00:00:00+00', timestamptz '2026-01-01 00:00:00+00',
                timestamptz '2026-01-01 00:00:00+00', timestamptz '2026-02-01 00:00:00+00',
                'MONTHLY', 'ps-ok')
            """);
      }
      Flyway latest =
          Flyway.configure()
              .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
              .locations("classpath:db/migration")
              .load();
      latest.migrate();
      latest.validate();
      assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("23");
      try (Connection connection = postgres.createConnection("");
          Statement statement = connection.createStatement()) {
        try (ResultSet columns =
            statement.executeQuery(
                """
                select count(*) from information_schema.columns
                where table_name = 'subscriptions'
                  and column_name in ('coverage_gap_start_at', 'coverage_gap_end_at')
                """)) {
          assertThat(columns.next()).isTrue();
          assertThat(columns.getInt(1)).isZero();
        }
      }
    }
  }

  private static void insertSubscription(
      Statement statement,
      UUID id,
      UUID ownerId,
      String plan,
      String status,
      String providerSubscriptionId,
      String startedAt,
      String expiresAt,
      boolean autoRenew,
      String pendingPlan,
      String pendingAt)
      throws Exception {
    String expires = expiresAt == null ? "null" : "timestamptz '" + expiresAt + "'";
    String pending = pendingPlan == null ? "null" : "'" + pendingPlan + "'";
    String pendingEffective = pendingAt == null ? "null" : "timestamptz '" + pendingAt + "'";
    statement.executeUpdate(
        """
        insert into subscriptions(
            id, owner_id, plan, status, provider, provider_subscription_id,
            started_at, expires_at, auto_renew_enabled, billing_anchor_at,
            pending_plan, pending_plan_effective_at, created_at, updated_at, version)
        values (
            '%s', '%s', '%s', '%s', 'MOCK', '%s',
            timestamptz '%s', %s, %s, timestamptz '%s',
            %s, %s, timestamptz '%s', timestamptz '%s', 0)
        """
            .formatted(
                id,
                ownerId,
                plan,
                status,
                providerSubscriptionId,
                startedAt,
                expires,
                autoRenew,
                startedAt,
                pending,
                pendingEffective,
                startedAt,
                startedAt));
  }
}
