package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.subscription.service.EntitlementService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class AccountsPremiumDropIT {

  @Container static final PostgreSQLContainer<?> EMPTY = new PostgreSQLContainer<>("postgres:17");

  @Container static final PostgreSQLContainer<?> UPGRADE = new PostgreSQLContainer<>("postgres:17");

  @Test
  void emptyDatabaseMigratesToVersionEighteenWithoutPremiumColumn() throws Exception {
    Flyway flyway = flyway(EMPTY, null);
    flyway.migrate();
    flyway.validate();
    assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("27");
    assertThat(flyway.info().pending()).isEmpty();
    try (Connection connection = EMPTY.createConnection("");
        Statement statement = connection.createStatement()) {
      assertPremiumColumnAbsent(statement);
    }
    flyway.migrate();
    assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("27");
  }

  @Test
  void upgradeFromVersionSeventeenPreservesAccountsWithoutBackfillingPremium() throws Exception {
    Flyway toSeventeen = flyway(UPGRADE, "17");
    toSeventeen.migrate();
    assertThat(toSeventeen.info().current().getVersion().getVersion()).isEqualTo("17");

    UUID freeId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    UUID legacyPremiumId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa2");
    UUID coveredId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa3");
    UUID expiredId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa4");
    UUID lifetimeId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa5");
    UUID refundedId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa6");
    UUID graceId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa7");
    UUID coveredSubscription = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb3");
    UUID expiredSubscription = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb4");
    UUID lifetimeSubscription = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb5");
    UUID refundedSubscription = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb6");
    UUID graceSubscription = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb7");
    UUID refundedPayment = UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc6");
    UUID wordId = UUID.fromString("dddddddd-dddd-dddd-dddd-ddddddddddd3");
    UUID planId = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee3");

    try (Connection connection = UPGRADE.createConnection("");
        Statement statement = connection.createStatement()) {
      insertAccount(statement, freeId, "free@example.org", false);
      insertAccount(statement, legacyPremiumId, "legacy@example.org", true);
      insertAccount(statement, coveredId, "covered@example.org", false);
      insertAccount(statement, expiredId, "expired@example.org", true);
      insertAccount(statement, lifetimeId, "life@example.org", true);
      insertAccount(statement, refundedId, "refund@example.org", false);
      insertAccount(statement, graceId, "grace@example.org", false);
      statement.executeUpdate(
          """
          insert into sessions(id, token_digest, owner_id, expires_at, created_at, updated_at)
          values (
              'ffffffff-ffff-ffff-ffff-fffffffffff3',
              'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
              'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa3',
              timestamptz '2027-01-01 00:00:00+00',
              timestamptz '2026-01-01 00:00:00+00',
              timestamptz '2026-01-01 00:00:00+00')
          """);
      statement.executeUpdate(
          """
          insert into usage_daily(
              id, owner_id, usage_date, addition_count, reminder_count, created_at, updated_at)
          values (
              '99999999-9999-9999-9999-999999999993',
              'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa3',
              date '2026-01-15',
              7,
              2,
              timestamptz '2026-01-15 12:00:00+00',
              timestamptz '2026-01-15 12:00:00+00')
          """);
      statement.executeUpdate(
          """
          insert into words(
              id, owner_id, word, language, synonyms_specified, created_at, updated_at, version)
          values (
              'dddddddd-dddd-dddd-dddd-ddddddddddd3',
              'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa3',
              'Eventually',
              'en',
              false,
              timestamptz '2026-01-15 12:00:00+00',
              timestamptz '2026-01-15 12:00:00+00',
              0)
          """);
      statement.executeUpdate(
          """
          insert into plans(
              id, owner_id, client_plan_id, start_at, minutes, reminder_count,
              created_at, updated_at)
          values (
              'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee3',
              'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa3',
              'abababab-abab-abab-abab-abababababab',
              timestamptz '2026-01-15 12:02:00+00',
              12,
              2,
              timestamptz '2026-01-15 12:00:00+00',
              timestamptz '2026-01-15 12:00:00+00')
          """);
      insertMonthly(
          statement,
          coveredSubscription,
          coveredId,
          "ACTIVE",
          "ps-covered",
          "2026-01-01 12:00:00+00",
          "2026-02-01 12:00:00+00",
          null);
      insertPayment(
          statement,
          UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc3"),
          coveredId,
          coveredSubscription,
          "PURCHASE_SUCCEEDED",
          "pt-covered",
          "2026-01-01 12:00:00+00",
          "2026-02-01 12:00:00+00",
          "MONTHLY",
          null);
      insertMonthly(
          statement,
          expiredSubscription,
          expiredId,
          "EXPIRED",
          "ps-expired",
          "2025-01-01 12:00:00+00",
          "2025-02-01 12:00:00+00",
          null);
      insertPayment(
          statement,
          UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc4"),
          expiredId,
          expiredSubscription,
          "PURCHASE_SUCCEEDED",
          "pt-expired",
          "2025-01-01 12:00:00+00",
          "2025-02-01 12:00:00+00",
          "MONTHLY",
          null);
      statement.executeUpdate(
          """
          insert into subscriptions(
              id, owner_id, plan, status, provider, provider_subscription_id,
              started_at, expires_at, auto_renew_enabled, billing_anchor_at,
              current_period_start, created_at, updated_at, version)
          values (
              'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb5',
              'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa5',
              'LIFETIME',
              'ACTIVE',
              'MOCK',
              'ps-life',
              timestamptz '2026-01-01 12:00:00+00',
              null,
              false,
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-01-01 12:00:00+00',
              0)
          """);
      insertPayment(
          statement,
          UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc5"),
          lifetimeId,
          lifetimeSubscription,
          "LIFETIME_ACTIVATED",
          "pt-life",
          "2026-01-01 12:00:00+00",
          null,
          "LIFETIME",
          null);
      insertMonthly(
          statement,
          refundedSubscription,
          refundedId,
          "REFUNDED",
          "ps-refund",
          "2026-01-01 12:00:00+00",
          "2026-02-01 12:00:00+00",
          null);
      insertPayment(
          statement,
          refundedPayment,
          refundedId,
          refundedSubscription,
          "PURCHASE_SUCCEEDED",
          "pt-refund",
          "2026-01-01 12:00:00+00",
          "2026-02-01 12:00:00+00",
          "MONTHLY",
          null);
      statement.executeUpdate(
          """
          insert into subscription_transactions(
              id, owner_id, subscription_id, provider, provider_event_id, provider_transaction_id,
              event_fingerprint, event_origin, event_type, status, amount, currency,
              occurred_at, recorded_at, original_transaction_id)
          values (
              'cccccccc-cccc-cccc-cccc-cccccccccc16',
              'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa6',
              'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb6',
              'MOCK',
              'pe-refund-full',
              'pt-refund-full',
              'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',
              'PROVIDER',
              'REFUND_FULL',
              'APPLIED',
              9.9900,
              'USD',
              timestamptz '2026-01-20 12:00:00+00',
              timestamptz '2026-01-20 12:00:00+00',
              'cccccccc-cccc-cccc-cccc-ccccccccccc6')
          """);
      statement.executeUpdate(
          """
          insert into subscriptions(
              id, owner_id, plan, status, provider, provider_subscription_id,
              started_at, expires_at, auto_renew_enabled, billing_anchor_at,
              current_period_start, grace_period_until, created_at, updated_at, version)
          values (
              'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb7',
              'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa7',
              'MONTHLY',
              'GRACE_PERIOD',
              'MOCK',
              'ps-grace',
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-02-01 12:00:00+00',
              true,
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-02-04 12:00:00+00',
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-01-01 12:00:00+00',
              0)
          """);
      insertPayment(
          statement,
          UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc7"),
          graceId,
          graceSubscription,
          "PURCHASE_SUCCEEDED",
          "pt-grace",
          "2026-01-01 12:00:00+00",
          "2026-02-01 12:00:00+00",
          "MONTHLY",
          null);
    }

    Flyway toTwentyOne = flyway(UPGRADE, "21");
    toTwentyOne.migrate();
    classifyFixtureWords(UPGRADE);
    Flyway latest = flyway(UPGRADE, null);
    latest.migrate();
    latest.validate();
    assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("27");
    assertThat(latest.info().pending()).isEmpty();

    try (Connection connection = UPGRADE.createConnection("");
        Statement statement = connection.createStatement()) {
      assertPremiumColumnAbsent(statement);
      assertThat(count(statement, "select count(*) from accounts")).isEqualTo(7);
      assertThat(count(statement, "select count(*) from sessions")).isEqualTo(1);
      assertThat(count(statement, "select addition_count from usage_daily")).isEqualTo(7);
      assertThat(count(statement, "select count(*) from words")).isEqualTo(1);
      assertThat(count(statement, "select count(*) from plans")).isEqualTo(1);
      assertThat(count(statement, "select count(*) from subscriptions")).isEqualTo(5);
      assertThat(count(statement, "select count(*) from subscription_transactions")).isEqualTo(6);
      assertThat(
              count(
                  statement,
                  "select count(*) from accounts where id = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa2'"))
          .isEqualTo(1);
    }

    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(AwordlaterApplication.class, MutableClockConfiguration.class)
            .profiles("test")
            .run(
                "--spring.datasource.url=" + UPGRADE.getJdbcUrl(),
                "--spring.datasource.username=" + UPGRADE.getUsername(),
                "--spring.datasource.password=" + UPGRADE.getPassword(),
                "--awordlater.payment.mock.enabled=true",
                "--server.port=0")) {
      context
          .getBean(MutableClockConfiguration.MutableClock.class)
          .setInstant(Instant.parse("2026-01-15T12:00:00Z"));
      EntitlementService entitlements = context.getBean(EntitlementService.class);
      assertThat(entitlements.resolve(freeId).isPremium()).isFalse();
      assertThat(entitlements.resolve(legacyPremiumId).isPremium()).isFalse();
      assertThat(entitlements.resolve(coveredId).isPremium()).isTrue();
      assertThat(entitlements.resolve(expiredId).isPremium()).isFalse();
      assertThat(entitlements.resolve(lifetimeId).isPremium()).isTrue();
      assertThat(entitlements.resolve(refundedId).isPremium()).isFalse();
      assertThat(entitlements.resolve(graceId).isPremium()).isTrue();
    }
    assertThat(wordId).isNotNull();
    assertThat(planId).isNotNull();
  }

  private static void classifyFixtureWords(PostgreSQLContainer<?> postgres) throws Exception {
    try (Connection connection = postgres.createConnection("");
        Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          update words
          set normalized_word = lower(btrim(word)),
              source_language = coalesce(source_language, 'en'),
              target_language = coalesce(target_language, 'tr')
          where normalized_word is null
             or source_language is null
             or target_language is null
          """);
    }
  }

  private Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var config =
        Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
            .locations("classpath:db/migration");
    if (target != null) {
      config.target(target);
    }
    return config.load();
  }

  private static void insertAccount(Statement statement, UUID id, String email, boolean premium)
      throws Exception {
    statement.executeUpdate(
        """
        insert into accounts(
            id, email, password_hash, time_zone, premium, created_at, updated_at, version)
        values (
            '%s', '%s', 'hash', 'UTC', %s,
            timestamptz '2026-01-01 00:00:00+00',
            timestamptz '2026-01-01 00:00:00+00',
            0)
        """
            .formatted(id, email, premium));
  }

  private static void insertMonthly(
      Statement statement,
      UUID id,
      UUID ownerId,
      String status,
      String providerSubscriptionId,
      String start,
      String end,
      String graceUntil)
      throws Exception {
    boolean occupying = "ACTIVE".equals(status) || "GRACE_PERIOD".equals(status);
    statement.executeUpdate(
        """
        insert into subscriptions(
            id, owner_id, plan, status, provider, provider_subscription_id,
            started_at, expires_at, auto_renew_enabled, billing_anchor_at,
            current_period_start, grace_period_until, refunded_at, created_at, updated_at, version)
        values (
            '%s', '%s', 'MONTHLY', '%s', 'MOCK', '%s',
            timestamptz '%s', timestamptz '%s', %s,
            timestamptz '%s', timestamptz '%s', %s, %s,
            timestamptz '%s', timestamptz '%s', 0)
        """
            .formatted(
                id,
                ownerId,
                status,
                providerSubscriptionId,
                start,
                end,
                occupying,
                start,
                start,
                graceUntil == null ? "null" : "timestamptz '" + graceUntil + "'",
                "REFUNDED".equals(status) ? "timestamptz '2026-01-20 12:00:00+00'" : "null",
                start,
                start));
  }

  private static void insertPayment(
      Statement statement,
      UUID id,
      UUID ownerId,
      UUID subscriptionId,
      String eventType,
      String transactionId,
      String start,
      String end,
      String plan,
      UUID original)
      throws Exception {
    statement.executeUpdate(
        """
        insert into subscription_transactions(
            id, owner_id, subscription_id, provider, provider_event_id, provider_transaction_id,
            event_fingerprint, event_origin, event_type, status, amount, currency,
            occurred_at, recorded_at, coverage_start_at, coverage_end_at, purchased_plan,
            provider_subscription_id, original_transaction_id)
        values (
            '%s', '%s', '%s', 'MOCK', 'pe-%s', '%s',
            'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
            'PROVIDER', '%s', 'APPLIED', 9.9900, 'USD',
            timestamptz '%s', timestamptz '%s', timestamptz '%s', %s, '%s',
            'ps-%s', %s)
        """
            .formatted(
                id,
                ownerId,
                subscriptionId,
                transactionId,
                transactionId,
                eventType,
                start,
                start,
                start,
                end == null ? "null" : "timestamptz '" + end + "'",
                plan,
                transactionId,
                original == null ? "null" : "'" + original + "'"));
  }

  private static void assertPremiumColumnAbsent(Statement statement) throws Exception {
    try (ResultSet columns =
        statement.executeQuery(
            """
            select count(*) from information_schema.columns
            where table_schema = 'public' and table_name = 'accounts' and column_name = 'premium'
            """)) {
      assertThat(columns.next()).isTrue();
      assertThat(columns.getInt(1)).isZero();
    }
  }

  private static int count(Statement statement, String sql) throws Exception {
    try (ResultSet result = statement.executeQuery(sql)) {
      assertThat(result.next()).isTrue();
      return result.getInt(1);
    }
  }
}
