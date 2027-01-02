package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.shared.exception.PersistenceFailure;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class SubscriptionIntegrityMigrationIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @BeforeEach
  void resetSchema() throws Exception {
    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      statement.execute("drop schema public cascade");
      statement.execute("create schema public");
    }
  }

  @Test
  void upgradesValidVersionTwelveRecordsWithoutRewritingHistory() throws Exception {
    migrateTo("12");
    UUID ownerId = UUID.randomUUID();
    UUID subscriptionId = UUID.randomUUID();
    UUID historyId = UUID.randomUUID();
    UUID wordId = UUID.randomUUID();
    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          insert into accounts(
              id, email, password_hash, time_zone, premium, created_at, updated_at, version)
          values (
              '%s',
              'v12@example.org',
              'hash',
              'UTC',
              true,
              timestamptz '2026-01-01 00:00:00+00',
              timestamptz '2026-01-01 00:00:00+00',
              0)
          """
              .formatted(ownerId));
      statement.executeUpdate(
          """
          insert into words(
              id, owner_id, word, language, synonyms_specified, created_at, updated_at, version)
          values (
              '%s',
              '%s',
              'Eventually',
              'en',
              false,
              timestamptz '2026-01-01 00:00:00+00',
              timestamptz '2026-01-01 00:00:00+00',
              0)
          """
              .formatted(wordId, ownerId));
      statement.executeUpdate(
          """
          insert into subscriptions(
              id, owner_id, plan, status, provider, provider_subscription_id,
              started_at, expires_at, auto_renew_enabled, created_at, updated_at, version)
          values (
              '%s',
              '%s',
              'MONTHLY',
              'ACTIVE',
              'MOCK',
              'v12-sub-%s',
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-02-01 12:00:00+00',
              true,
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-01-01 12:00:00+00',
              0)
          """
              .formatted(subscriptionId, ownerId, subscriptionId));
      statement.executeUpdate(
          """
          insert into subscription_transactions(
              id, owner_id, subscription_id, provider, provider_event_id, provider_transaction_id,
              event_fingerprint, event_origin, event_type, status, amount, currency,
              occurred_at, recorded_at)
          values (
              '%s',
              '%s',
              '%s',
              'MOCK',
              'v12-event-%s',
              'v12-txn',
              'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
              'PROVIDER',
              'PURCHASE_SUCCEEDED',
              'APPLIED',
              10.0000,
              'USD',
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-01-01 12:00:00+00')
          """
              .formatted(historyId, ownerId, subscriptionId, historyId));
    }

    flyway("21").migrate();
    classifyFixtureWords();
    Flyway latest = flyway(null);
    latest.migrate();
    latest.validate();
    assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("35");

    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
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
      }
      try (ResultSet word =
          statement.executeQuery("select word from words where id = '" + wordId + "'")) {
        assertThat(word.next()).isTrue();
        assertThat(word.getString(1)).isEqualTo("Eventually");
      }
      try (ResultSet subscription =
          statement.executeQuery(
              "select provider_subscription_id, status from subscriptions where id = '"
                  + subscriptionId
                  + "'")) {
        assertThat(subscription.next()).isTrue();
        assertThat(subscription.getString(1)).isEqualTo("v12-sub-" + subscriptionId);
        assertThat(subscription.getString(2)).isEqualTo("ACTIVE");
      }
      try (ResultSet history =
          statement.executeQuery(
              "select provider_event_id from subscription_transactions where id = '"
                  + historyId
                  + "'")) {
        assertThat(history.next()).isTrue();
        assertThat(history.getString(1)).isEqualTo("v12-event-" + historyId);
      }
      try (ResultSet constraints =
          statement.executeQuery(
              """
              select count(*) from pg_constraint
              where conname = 'uq_subscriptions_owner_id'
              """)) {
        assertThat(constraints.next()).isTrue();
        assertThat(constraints.getInt(1)).isZero();
      }
    }
    assertThat(ownerId).isNotNull();
    assertThat(subscriptionId).isNotNull();
    assertThat(historyId).isNotNull();
  }

  @Test
  void rejectsInconsistentVersionTwelveTerminalAutoRenewRows() throws Exception {
    migrateTo("12");
    UUID ownerId = UUID.randomUUID();
    UUID subscriptionId = UUID.randomUUID();
    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          insert into accounts(
              id, email, password_hash, time_zone, premium, created_at, updated_at, version)
          values (
              '%s',
              'bad-v12-%s@example.org',
              'hash',
              'UTC',
              false,
              timestamptz '2026-01-01 00:00:00+00',
              timestamptz '2026-01-01 00:00:00+00',
              0)
          """
              .formatted(ownerId, ownerId));
      statement.executeUpdate(
          """
          insert into subscriptions(
              id, owner_id, plan, status, provider, provider_subscription_id,
              started_at, expires_at, auto_renew_enabled, created_at, updated_at, version)
          values (
              '%s',
              '%s',
              'MONTHLY',
              'EXPIRED',
              'MOCK',
              'bad-expired-%s',
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-02-01 12:00:00+00',
              true,
              timestamptz '2026-01-01 12:00:00+00',
              timestamptz '2026-01-01 12:00:00+00',
              0)
          """
              .formatted(subscriptionId, ownerId, subscriptionId));
    }

    FlywayException failure =
        catchThrowableOfType(() -> flyway(null).migrate(), FlywayException.class);
    assertThat(failure).isNotNull();
    PersistenceFailure classified = new PersistenceExceptionClassifier().classify(failure);
    assertThat(classified.sqlState()).isEqualTo("23514");
    if (classified.constraintName() != null) {
      assertThat(classified.constraintName()).isEqualTo("ck_subscriptions_terminal_auto_renew");
    }
    Flyway failed = flyway(null);
    assertThat(failed.info().current().getVersion().getVersion()).isEqualTo("12");
    assertThat(failed.info().applied())
        .noneMatch(
            info ->
                info.getVersion() != null
                    && "13".equals(info.getVersion().getVersion())
                    && info.getState() == MigrationState.SUCCESS);

    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      try (ResultSet columns =
          statement.executeQuery(
              """
              select count(*) from information_schema.columns
              where table_schema = 'public'
                and table_name = 'subscriptions'
                and column_name = 'billing_anchor_at'
              """)) {
        assertThat(columns.next()).isTrue();
        assertThat(columns.getInt(1)).isZero();
      }
      try (ResultSet row =
          statement.executeQuery(
              "select status, auto_renew_enabled from subscriptions where id = '"
                  + subscriptionId
                  + "'")) {
        assertThat(row.next()).isTrue();
        assertThat(row.getString(1)).isEqualTo("EXPIRED");
        assertThat(row.getBoolean(2)).isTrue();
      }
      statement.executeUpdate(
          "update subscriptions set auto_renew_enabled = false where id = '"
              + subscriptionId
              + "'");
    }

    Flyway repaired = flyway(null);
    repaired.migrate();
    repaired.validate();
    assertThat(repaired.info().current().getVersion().getVersion()).isEqualTo("35");
    assertThat(repaired.info().pending()).isEmpty();
  }

  private void classifyFixtureWords() throws Exception {
    try (Connection connection = POSTGRES.createConnection("");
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

  private void migrateTo(String version) {
    flyway(version).migrate();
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
