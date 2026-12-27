package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashSet;
import java.util.Set;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class FlywaySchemaMigrationIT {

  private static final Set<String> APPLICATION_TABLES =
      Set.of(
          "accounts",
          "sessions",
          "words",
          "word_meanings",
          "word_synonyms",
          "plans",
          "plan_events",
          "usage_daily");

  private static final Set<String> REQUIRED_CONSTRAINTS =
      Set.of(
          "pk_accounts",
          "uq_accounts_email",
          "ck_accounts_email_not_blank",
          "pk_sessions",
          "uq_sessions_token_digest",
          "fk_sessions_owner",
          "pk_words",
          "fk_words_owner",
          "ck_words_word_not_blank",
          "pk_word_meanings",
          "fk_word_meanings_word",
          "ck_word_meanings_position",
          "ck_word_meanings_not_blank",
          "pk_word_synonyms",
          "fk_word_synonyms_word",
          "ck_word_synonyms_position",
          "ck_word_synonyms_not_blank",
          "pk_plans",
          "uq_plans_owner_client_plan",
          "fk_plans_owner",
          "ck_plans_minutes",
          "ck_plans_reminder_count",
          "ck_plans_count_lte_minutes",
          "pk_plan_events",
          "uq_plan_events_plan_position",
          "fk_plan_events_plan",
          "ck_plan_events_position",
          "pk_usage_daily",
          "uq_usage_daily_owner_date",
          "fk_usage_daily_owner",
          "ck_usage_daily_addition_count",
          "ck_usage_daily_reminder_count");

  private static final Set<String> REQUIRED_INDEXES =
      Set.of(
          "pk_accounts",
          "uq_accounts_email",
          "pk_sessions",
          "uq_sessions_token_digest",
          "pk_words",
          "idx_words_owner_updated",
          "pk_word_meanings",
          "pk_word_synonyms",
          "pk_plans",
          "uq_plans_owner_client_plan",
          "pk_plan_events",
          "uq_plan_events_plan_position",
          "pk_usage_daily",
          "uq_usage_daily_owner_date");

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired DataSource dataSource;

  @Autowired Flyway flyway;

  @Test
  void emptyDatabaseAppliesNineSuccessfulMigrations() {
    MigrationInfo[] applied = flyway.info().applied();
    assertThat(applied).hasSize(9);
    assertThat(applied)
        .extracting(info -> info.getVersion().getVersion())
        .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9");
    assertThat(applied)
        .extracting(MigrationInfo::getScript)
        .containsExactly(
            "V1__create_accounts.sql",
            "V2__create_sessions.sql",
            "V3__create_words.sql",
            "V4__create_word_meanings.sql",
            "V5__create_word_synonyms.sql",
            "V6__create_plans.sql",
            "V7__create_plan_events.sql",
            "V8__create_usage_daily.sql",
            "V9__create_indexes.sql");
    assertThat(applied).allMatch(info -> info.getState() == MigrationState.SUCCESS);
  }

  @Test
  void expectedTablesConstraintsAndIndexesExist() throws Exception {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      assertThat(queryStrings(statement, tablesSql())).containsAll(APPLICATION_TABLES);
      assertThat(queryStrings(statement, constraintsSql())).containsAll(REQUIRED_CONSTRAINTS);
      assertThat(queryStrings(statement, indexesSql())).containsAll(REQUIRED_INDEXES);
      assertThat(queryStrings(statement, planEventWordForeignKeysSql())).isEmpty();
    }
  }

  @Test
  void applicationTablesHaveNoJsonbColumns() throws Exception {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet result =
            statement.executeQuery(
                """
                select table_name, column_name
                from information_schema.columns
                where table_schema = 'public'
                  and table_name <> 'flyway_schema_history'
                  and data_type = 'jsonb'
                """)) {
      assertThat(result.next()).isFalse();
    }
  }

  @Test
  void flywayValidationSucceedsAndNoPendingMigrationsRemain() {
    flyway.validate();
    assertThat(flyway.info().pending()).isEmpty();
    assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("9");
  }

  @Test
  void repeatedApplicationStartupSucceeds() {
    try (ConfigurableApplicationContext restarted =
        new SpringApplicationBuilder(AwordlaterApplication.class)
            .run(
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--server.port=0")) {
      assertThat(restarted.isActive()).isTrue();
      Flyway restartedFlyway = restarted.getBean(Flyway.class);
      restartedFlyway.validate();
      assertThat(restartedFlyway.info().pending()).isEmpty();
      assertThat(restartedFlyway.info().applied()).hasSize(9);
    }
  }

  private static String tablesSql() {
    return """
        select table_name
        from information_schema.tables
        where table_schema = 'public'
          and table_type = 'BASE TABLE'
        """;
  }

  private static String constraintsSql() {
    return """
        select c.conname
        from pg_constraint c
        join pg_class t on t.oid = c.conrelid
        join pg_namespace n on n.oid = t.relnamespace
        where n.nspname = 'public'
          and t.relname <> 'flyway_schema_history'
        """;
  }

  private static String indexesSql() {
    return """
        select indexname
        from pg_indexes
        where schemaname = 'public'
          and tablename <> 'flyway_schema_history'
        """;
  }

  private static String planEventWordForeignKeysSql() {
    return """
        select c.conname
        from pg_constraint c
        join pg_class t on t.oid = c.conrelid
        join pg_namespace n on n.oid = t.relnamespace
        join pg_class r on r.oid = c.confrelid
        where n.nspname = 'public'
          and t.relname = 'plan_events'
          and c.contype = 'f'
          and r.relname = 'words'
        """;
  }

  private static Set<String> queryStrings(Statement statement, String sql) throws Exception {
    Set<String> values = new LinkedHashSet<>();
    try (ResultSet result = statement.executeQuery(sql)) {
      while (result.next()) {
        values.add(result.getString(1));
      }
    }
    return values;
  }
}
