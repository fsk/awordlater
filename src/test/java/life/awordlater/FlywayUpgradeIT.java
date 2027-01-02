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
      assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("40");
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

  @Test
  void versionTwentyNineLearningStateSurvivesUpgrade() throws Exception {
    PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17");
    postgres.start();
    try {
      Flyway toTwentyNine =
          Flyway.configure()
              .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
              .locations("classpath:db/migration")
              .target("29")
              .load();
      toTwentyNine.migrate();
      UUID ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
      UUID wordId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
      UUID interactionId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
      UUID cycleId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
      try (Connection connection = postgres.createConnection("");
          Statement statement = connection.createStatement()) {
        statement.executeUpdate(
            """
            insert into accounts(
                id, email, password_hash, time_zone, created_at, updated_at, version)
            values (
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'learn-upgrade@example.org',
                'hash',
                'UTC',
                timestamptz '2026-01-01 00:00:00+00',
                timestamptz '2026-01-01 00:00:00+00',
                0)
            """);
        statement.executeUpdate(
            """
            insert into words(
                id, owner_id, word, normalized_word, source_language, target_language,
                created_at, updated_at, version, content_revision, learned_at)
            values (
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'abandon',
                'abandon',
                'en',
                'tr',
                timestamptz '2026-01-01 00:00:00+00',
                timestamptz '2026-01-01 00:00:00+00',
                0,
                1,
                timestamptz '2026-01-02 00:00:00+00')
            """);
        statement.executeUpdate(
            """
            insert into word_senses(id, word_id, meaning, position)
            values (
                'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee',
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                'terk etmek',
                0)
            """);
        statement.executeUpdate(
            """
            insert into learning_progress(
                word_id, owner_id, recall_level, remembered_count, not_remembered_count,
                last_studied_at, last_outcome, next_review_at, algorithm_version,
                created_at, updated_at, version)
            values (
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                1, 1, 0,
                timestamptz '2026-01-01 12:00:00+00',
                'REMEMBERED',
                timestamptz '2026-01-02 12:00:00+00',
                '1',
                timestamptz '2026-01-01 12:00:00+00',
                timestamptz '2026-01-01 12:00:00+00',
                0)
            """);
        statement.executeUpdate(
            """
            insert into learning_interactions(
                id, owner_id, request_id, word_id, mode, delivered_at, assessed_at, assessment)
            values (
                'cccccccc-cccc-cccc-cccc-cccccccccccc',
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'ffffffff-ffff-ffff-ffff-ffffffffffff',
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                'RANDOM',
                timestamptz '2026-01-01 12:00:00+00',
                timestamptz '2026-01-01 12:01:00+00',
                'REMEMBERED')
            """);
        statement.executeUpdate(
            """
            insert into learning_history(
                id, owner_id, word_id, interaction_id, mode, outcome, outcome_source,
                occurred_at, local_date, content_revision)
            values (
                '99999999-9999-9999-9999-999999999999',
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                'cccccccc-cccc-cccc-cccc-cccccccccccc',
                'RANDOM',
                'REMEMBERED',
                'SELF_ASSESSMENT',
                timestamptz '2026-01-01 12:01:00+00',
                date '2026-01-01',
                1)
            """);
        statement.executeUpdate(
            """
            insert into learning_random_cycles(owner_id, cycle_id, started_at, previous_word_id)
            values (
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'dddddddd-dddd-dddd-dddd-dddddddddddd',
                timestamptz '2026-01-01 12:00:00+00',
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb')
            """);
        statement.executeUpdate(
            """
            insert into learning_random_cycle_words(
                cycle_id, owner_id, word_id, selection_key, selected_at)
            values (
                'dddddddd-dddd-dddd-dddd-dddddddddddd',
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                42,
                timestamptz '2026-01-01 12:00:00+00')
            """);
      }
      Flyway latest =
          Flyway.configure()
              .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
              .locations("classpath:db/migration")
              .load();
      latest.migrate();
      latest.validate();
      assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("40");
      try (Connection connection = postgres.createConnection("");
          Statement statement = connection.createStatement()) {
        try (ResultSet progress =
            statement.executeQuery(
                """
                select remembered_count, scheduled_kind, algorithm_version
                from learning_progress
                where word_id = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb'
                """)) {
          assertThat(progress.next()).isTrue();
          assertThat(progress.getInt("remembered_count")).isEqualTo(1);
          assertThat(progress.getString("scheduled_kind")).isEqualTo("REVIEW");
          assertThat(progress.getString("algorithm_version")).isEqualTo("1");
        }
        try (ResultSet interaction =
            statement.executeQuery(
                """
                select content_revision, snapshot_remembered_count
                from learning_interactions
                where id = 'cccccccc-cccc-cccc-cccc-cccccccccccc'
                """)) {
          assertThat(interaction.next()).isTrue();
          assertThat(interaction.getLong("content_revision")).isEqualTo(1);
          assertThat(interaction.getObject("snapshot_remembered_count")).isNull();
        }
        try (ResultSet history =
            statement.executeQuery(
                """
                select scheduling_algorithm_version
                from learning_history
                where id = '99999999-9999-9999-9999-999999999999'
                """)) {
          assertThat(history.next()).isTrue();
          assertThat(history.getString("scheduling_algorithm_version")).isNull();
        }
        try (ResultSet round =
            statement.executeQuery(
                """
                select round_id, previous_word_id
                from learning_study_rounds
                where owner_id = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa' and mode = 'RANDOM'
                """)) {
          assertThat(round.next()).isTrue();
          assertThat(round.getObject("round_id", UUID.class)).isEqualTo(cycleId);
        }
        try (ResultSet retention =
            statement.executeQuery(
                """
                select retention_stage, active
                from learning_retention
                where word_id = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb'
                """)) {
          assertThat(retention.next()).isTrue();
          assertThat(retention.getInt("retention_stage")).isZero();
          assertThat(retention.getBoolean("active")).isTrue();
        }
        try (ResultSet legacy =
            statement.executeQuery(
                """
                select count(*) from information_schema.tables
                where table_schema = 'public'
                  and table_name in ('learning_random_cycles', 'learning_random_cycle_words')
                """)) {
          assertThat(legacy.next()).isTrue();
          assertThat(legacy.getInt(1)).isZero();
        }
      }
      assertThat(ownerId).isNotNull();
      assertThat(wordId).isNotNull();
      assertThat(interactionId).isNotNull();
      try (Connection connection = postgres.createConnection("");
          Statement statement = connection.createStatement();
          ResultSet verified =
              statement.executeQuery(
                  """
                  select delivery_verified, learning_revision
                  from learning_interactions
                  where id = 'cccccccc-cccc-cccc-cccc-cccccccccccc'
                  """)) {
        assertThat(verified.next()).isTrue();
        assertThat(verified.getBoolean("delivery_verified")).isTrue();
        assertThat(verified.getLong("learning_revision")).isZero();
      }
    } finally {
      postgres.stop();
    }
  }

  @Test
  void versionThirtyFiveLearningStateSurvivesUpgradeAndCorrectsRetentionTimezone()
      throws Exception {
    PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17");
    postgres.start();
    try {
      Flyway toThirtyFive =
          Flyway.configure()
              .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
              .locations("classpath:db/migration")
              .target("35")
              .load();
      toThirtyFive.migrate();
      try (Connection connection = postgres.createConnection("");
          Statement statement = connection.createStatement()) {
        statement.executeUpdate(
            """
            insert into accounts(
                id, email, password_hash, time_zone, created_at, updated_at, version)
            values (
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'v35-upgrade@example.org',
                'hash',
                'Europe/Istanbul',
                timestamptz '2026-01-01 00:00:00+00',
                timestamptz '2026-01-01 00:00:00+00',
                0)
            """);
        statement.executeUpdate(
            """
            insert into words(
                id, owner_id, word, normalized_word, source_language, target_language,
                created_at, updated_at, version, content_revision, learned_at, eligibility_changed_at)
            values (
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'abandon',
                'abandon',
                'en',
                'tr',
                timestamptz '2026-01-01 00:00:00+00',
                timestamptz '2026-01-01 00:00:00+00',
                0,
                1,
                timestamptz '2026-03-01 09:00:00+00',
                timestamptz '2026-03-01 09:00:00+00')
            """);
        statement.executeUpdate(
            """
            insert into learning_retention(
                word_id, owner_id, retention_stage, next_retention_at, last_retention_at,
                retention_algorithm_version, active, created_at, updated_at, version)
            values (
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                0,
                timestamptz '2026-03-01 09:00:00+00' + interval '30 days',
                null,
                '1',
                true,
                timestamptz '2026-03-01 09:00:00+00',
                timestamptz '2026-03-01 09:00:00+00',
                0)
            """);
        statement.executeUpdate(
            """
            insert into learning_interactions(
                id, owner_id, request_id, word_id, mode, delivered_at, content_revision, purpose)
            values (
                'cccccccc-cccc-cccc-cccc-cccccccccccc',
                'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
                'ffffffff-ffff-ffff-ffff-ffffffffffff',
                'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
                'RANDOM',
                timestamptz '2026-03-01 10:00:00+00',
                1,
                'STANDARD')
            """);
      }
      Flyway latest =
          Flyway.configure()
              .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
              .locations("classpath:db/migration")
              .load();
      latest.migrate();
      latest.validate();
      assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("40");
      try (Connection connection = postgres.createConnection("");
          Statement statement = connection.createStatement()) {
        try (ResultSet retention =
            statement.executeQuery(
                """
                select next_retention_at
                from learning_retention
                where word_id = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb'
                """)) {
          assertThat(retention.next()).isTrue();
          assertThat(retention.getTimestamp("next_retention_at").toInstant())
              .isEqualTo(java.time.Instant.parse("2026-03-31T09:00:00Z"));
        }
        try (ResultSet outstanding =
            statement.executeQuery(
                """
                select delivery_verified
                from learning_interactions
                where id = 'cccccccc-cccc-cccc-cccc-cccccccccccc'
                """)) {
          assertThat(outstanding.next()).isTrue();
          assertThat(outstanding.getBoolean("delivery_verified")).isFalse();
        }
      }
    } finally {
      postgres.stop();
    }
  }
}
