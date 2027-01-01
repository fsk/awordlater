package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class V22PreflightIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void preflightDetectsLegacyMeaningsMissingFromModernSenses() throws Exception {
    Flyway toTwentyOne =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration")
            .target("21")
            .load();
    toTwentyOne.migrate();
    try (Connection connection = POSTGRES.createConnection("");
        Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          insert into accounts(
              id, email, password_hash, time_zone, created_at, updated_at, version)
          values (
              'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
              'preflight@example.org',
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
          insert into word_meanings(word_id, meaning, position)
          values ('bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', 'terk etmek', 0)
          """);
      try (ResultSet missing =
          statement.executeQuery(
              """
              select count(*)
              from word_meanings m
              where not exists (
                  select 1 from word_senses s
                  where s.word_id = m.word_id
                    and s.meaning = m.meaning
                    and s.position = m.position)
              """)) {
        assertThat(missing.next()).isTrue();
        assertThat(missing.getInt(1)).isEqualTo(1);
      }
      try (ResultSet unsensed =
          statement.executeQuery(
              """
              select count(*) from words w
              where not exists (select 1 from word_senses s where s.word_id = w.id)
              """)) {
        assertThat(unsensed.next()).isTrue();
        assertThat(unsensed.getInt(1)).isEqualTo(1);
      }
    }
  }
}
