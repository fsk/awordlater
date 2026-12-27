package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class FlywayLegacyMigrationIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void migratesLegacySchemaAndPreservesBusinessData() throws Exception {
    UUID accountId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    UUID wordId = UUID.fromString("22222222-2222-2222-2222-222222222222");
    UUID planId = UUID.fromString("33333333-3333-3333-3333-333333333333");
    try (Connection connection =
            DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Statement statement = connection.createStatement()) {
      statement.execute(
          """
                    create table accounts (
                     id uuid primary key default gen_random_uuid(),
                     email text unique not null, password_hash text not null,
                     zone text not null, premium boolean not null default false
                    );
                    create table sessions (
                     digest text primary key, owner uuid not null references accounts on delete cascade,
                     expires timestamptz not null default now()+interval '30 days'
                    );
                    create table words (
                     id uuid primary key default gen_random_uuid(),
                     owner uuid not null references accounts on delete cascade,
                     content jsonb not null, updated timestamptz not null default now()
                    );
                    create table usage_daily (
                     owner uuid references accounts on delete cascade, day date,
                     additions integer not null default 0, reminders integer not null default 0,
                     primary key(owner, day)
                    );
                    create table plans (
                     owner uuid references accounts on delete cascade, id uuid,
                     request jsonb not null, events jsonb not null, primary key(owner,id)
                    );
                    """);
      statement.execute(
          """
                    insert into accounts(id,email,password_hash,zone,premium)
                    values ('%s','legacy@example.org','hash','Europe/Istanbul',false)
                    """
              .formatted(accountId));
      statement.execute(
          """
                    insert into sessions(digest,owner,expires)
                    values ('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa','%s','2030-01-01T00:00:00Z')
                    """
              .formatted(accountId));
      statement.execute(
          """
                    insert into words(id,owner,content,updated)
                    values ('%s','%s','{"word":"Eventually","meanings":["Sonunda","Nihayetinde"],"synonyms":null,"language":null}','2026-01-02T03:04:05Z')
                    """
              .formatted(wordId, accountId));
      statement.execute(
          """
                    insert into usage_daily(owner,day,additions,reminders)
                    values ('%s','2026-01-02',3,4)
                    """
              .formatted(accountId));
      statement.execute(
          """
                    insert into plans(owner,id,request,events)
                    values ('%s','%s',
                      '{"start":"2030-01-01T08:00:00Z","minutes":12,"count":2}',
                      '[{"at":"2030-01-01T08:01:00Z","wordId":"%s"},{"at":"2030-01-01T08:02:00Z","wordId":"%s"}]')
                    """
              .formatted(accountId, planId, wordId, wordId));
    }

    Flyway.configure()
        .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .locations("classpath:db/migration")
        .baselineOnMigrate(true)
        .baselineVersion("1")
        .load()
        .migrate();

    try (Connection connection =
            DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Statement statement = connection.createStatement()) {
      try (ResultSet accounts =
          statement.executeQuery(
              "select email, time_zone from accounts where id = '" + accountId + "'")) {
        assertThat(accounts.next()).isTrue();
        assertThat(accounts.getString("email")).isEqualTo("legacy@example.org");
        assertThat(accounts.getString("time_zone")).isEqualTo("Europe/Istanbul");
      }
      try (ResultSet sessions =
          statement.executeQuery(
              "select token_digest from sessions where owner_id = '" + accountId + "'")) {
        assertThat(sessions.next()).isTrue();
        assertThat(sessions.getString("token_digest"))
            .isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
      }
      try (ResultSet words =
          statement.executeQuery(
              "select word, synonyms_specified, language from words where id = '" + wordId + "'")) {
        assertThat(words.next()).isTrue();
        assertThat(words.getString("word")).isEqualTo("Eventually");
        assertThat(words.getBoolean("synonyms_specified")).isFalse();
        assertThat(words.getString("language")).isNull();
      }
      try (ResultSet meanings =
          statement.executeQuery(
              "select meaning from word_meanings where word_id = '"
                  + wordId
                  + "' order by position")) {
        assertThat(meanings.next()).isTrue();
        assertThat(meanings.getString(1)).isEqualTo("Sonunda");
        assertThat(meanings.next()).isTrue();
        assertThat(meanings.getString(1)).isEqualTo("Nihayetinde");
      }
      try (ResultSet usage =
          statement.executeQuery(
              "select addition_count, reminder_count from usage_daily where owner_id = '"
                  + accountId
                  + "'")) {
        assertThat(usage.next()).isTrue();
        assertThat(usage.getInt(1)).isEqualTo(3);
        assertThat(usage.getInt(2)).isEqualTo(4);
      }
      try (ResultSet plans =
          statement.executeQuery(
              "select client_plan_id, minutes, reminder_count from plans where owner_id = '"
                  + accountId
                  + "'")) {
        assertThat(plans.next()).isTrue();
        assertThat(plans.getObject("client_plan_id", UUID.class)).isEqualTo(planId);
        assertThat(plans.getInt("minutes")).isEqualTo(12);
        assertThat(plans.getInt("reminder_count")).isEqualTo(2);
      }
      try (ResultSet events =
          statement.executeQuery("select position from plan_events order by position")) {
        assertThat(events.next()).isTrue();
        assertThat(events.getInt(1)).isZero();
        assertThat(events.next()).isTrue();
        assertThat(events.getInt(1)).isEqualTo(1);
      }
      try (ResultSet jsonb =
          statement.executeQuery(
              """
                    select count(*) from information_schema.columns
                    where table_schema='public' and data_type='jsonb'
                    """)) {
        assertThat(jsonb.next()).isTrue();
        assertThat(jsonb.getInt(1)).isZero();
      }
    }
  }
}
