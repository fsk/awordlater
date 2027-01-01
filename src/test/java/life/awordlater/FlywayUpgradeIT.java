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
class FlywayUpgradeIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void unclassifiedHistoricalVocabularyBlocksDestructiveConsolidation() throws Exception {
    Flyway toNine =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration")
            .target("9")
            .load();
    toNine.migrate();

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

    Flyway toTwentyOne =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration")
            .target("21")
            .load();
    toTwentyOne.migrate();
    Flyway latest =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration")
            .load();
    assertThatThrownBy(latest::migrate).isInstanceOf(FlywayException.class);
    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      try (ResultSet word =
          statement.executeQuery(
              """
              select word, source_language, target_language, normalized_word
              from words where id = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb'
              """)) {
        assertThat(word.next()).isTrue();
        assertThat(word.getString("word")).isEqualTo("Eventually");
        assertThat(word.getString("source_language")).isNull();
        assertThat(word.getString("target_language")).isNull();
        assertThat(word.getString("normalized_word")).isNull();
      }
      try (ResultSet meanings = statement.executeQuery("select count(*) from word_meanings")) {
        assertThat(meanings.next()).isTrue();
        assertThat(meanings.getInt(1)).isEqualTo(1);
      }
    }
  }

  @Test
  void classifiedVocabularySurvivesConsolidation() throws Exception {
    PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17");
    postgres.start();
    try {
      Flyway toTwentyOne =
          Flyway.configure()
              .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
              .locations("classpath:db/migration")
              .target("21")
              .load();
      toTwentyOne.migrate();
      UUID wordId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
      try (Connection connection = postgres.createConnection("");
          Statement statement = connection.createStatement()) {
        statement.executeUpdate(
            """
            insert into accounts(
                id, email, password_hash, time_zone, created_at, updated_at, version)
            values (
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'classified@example.org',
                'hash',
                'UTC',
                timestamptz '2026-01-01 00:00:00+00',
                timestamptz '2026-01-01 00:00:00+00',
                0)
            """);
        statement.executeUpdate(
            """
            insert into words(
                id, owner_id, word, language, synonyms_specified, normalized_word,
                source_language, target_language, created_at, updated_at, version)
            values (
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'abandon',
                null,
                false,
                'abandon',
                'en',
                'tr',
                timestamptz '2026-01-01 00:00:00+00',
                timestamptz '2026-01-01 00:00:00+00',
                0)
            """);
        statement.executeUpdate(
            """
            insert into word_senses(id, word_id, meaning, position)
            values (
                'cccccccc-cccc-cccc-cccc-cccccccccccc',
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                'terk etmek',
                0)
            """);
      }
      Flyway latest =
          Flyway.configure()
              .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
              .locations("classpath:db/migration")
              .load();
      latest.migrate();
      latest.validate();
      assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("29");
      try (Connection connection = postgres.createConnection("");
          Statement statement = connection.createStatement()) {
        try (ResultSet word =
            statement.executeQuery(
                """
                select word, source_language, target_language, normalized_word
                from words where id = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb'
                """)) {
          assertThat(word.next()).isTrue();
          assertThat(word.getString("source_language")).isEqualTo("en");
          assertThat(word.getString("target_language")).isEqualTo("tr");
        }
        try (ResultSet senses =
            statement.executeQuery(
                "select meaning from word_senses where word_id = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb'")) {
          assertThat(senses.next()).isTrue();
          assertThat(senses.getString("meaning")).isEqualTo("terk etmek");
        }
        try (ResultSet legacy =
            statement.executeQuery(
                """
                select count(*) from information_schema.tables
                where table_schema = 'public' and table_name in ('word_meanings', 'word_synonyms')
                """)) {
          assertThat(legacy.next()).isTrue();
          assertThat(legacy.getInt(1)).isZero();
        }
        try (ResultSet learned =
            statement.executeQuery(
                """
                select learned_at from words
                where id = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb'
                """)) {
          assertThat(learned.next()).isTrue();
          assertThat(learned.getTimestamp("learned_at")).isNull();
        }
        try (ResultSet progress =
            statement.executeQuery("select count(*) from learning_progress")) {
          assertThat(progress.next()).isTrue();
          assertThat(progress.getInt(1)).isZero();
        }
      }
      assertThat(wordId).isNotNull();
    } finally {
      postgres.stop();
    }
  }
}
