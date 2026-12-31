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
class FlywayUpgradeIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void migratesFromVersionNineWithoutBackfillOrDataLoss() throws Exception {
    Flyway toNine =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration")
            .target("9")
            .load();
    toNine.migrate();
    assertThat(toNine.info().current().getVersion().getVersion()).isEqualTo("9");

    UUID accountId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    UUID wordId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          insert into accounts(
              id, email, password_hash, time_zone, premium, created_at, updated_at, version)
          values (
              'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
              'upgrade@example.org',
              'hash',
              'UTC',
              true,
              timestamptz '2026-01-01 00:00:00+00',
              timestamptz '2026-01-01 00:00:00+00',
              0)
          """);
      statement.executeUpdate(
          """
          insert into words(
              id, owner_id, word, language, synonyms_specified, created_at, updated_at, version)
          values (
              'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
              'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
              'Eventually',
              'en',
              false,
              timestamptz '2026-01-01 00:00:00+00',
              timestamptz '2026-01-01 00:00:00+00',
              0)
          """);
      statement.executeUpdate(
          """
          insert into word_meanings(word_id, meaning, position)
          values (
              'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
              'Sonunda',
              0)
          """);
    }

    Flyway latest =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration")
            .load();
    latest.migrate();
    latest.validate();
    assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("21");
    assertThat(latest.info().pending()).isEmpty();

    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      try (ResultSet account =
          statement.executeQuery(
              "select email from accounts where id = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa'")) {
        assertThat(account.next()).isTrue();
        assertThat(account.getString("email")).isEqualTo("upgrade@example.org");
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
      try (ResultSet word =
          statement.executeQuery(
              """
              select word, language, source_language, target_language, normalized_word, deleted_at
              from words where id = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb'
              """)) {
        assertThat(word.next()).isTrue();
        assertThat(word.getString("word")).isEqualTo("Eventually");
        assertThat(word.getString("language")).isEqualTo("en");
        assertThat(word.getString("source_language")).isNull();
        assertThat(word.getString("target_language")).isNull();
        assertThat(word.getString("normalized_word")).isNull();
        assertThat(word.getTimestamp("deleted_at")).isNull();
      }
      try (ResultSet senses =
          statement.executeQuery(
              """
              select meaning, position from word_senses
              where word_id = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb'
              """)) {
        assertThat(senses.next()).isTrue();
        assertThat(senses.getString("meaning")).isEqualTo("Sonunda");
        assertThat(senses.getInt("position")).isZero();
        assertThat(senses.next()).isFalse();
      }
      try (ResultSet subscriptions = statement.executeQuery("select count(*) from subscriptions")) {
        assertThat(subscriptions.next()).isTrue();
        assertThat(subscriptions.getInt(1)).isZero();
      }
    }
    assertThat(accountId).isNotNull();
    assertThat(wordId).isNotNull();
  }
}
