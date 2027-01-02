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
          "plans",
          "plan_events",
          "usage_daily",
          "subscriptions",
          "subscription_transactions",
          "subscription_purchase_requests",
          "subscription_renewal_requests",
          "devices",
          "device_selection_tokens",
          "word_senses",
          "word_lexical_relations",
          "word_examples",
          "account_language_pairs");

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
          "ck_usage_daily_reminder_count",
          "pk_subscriptions",
          "uq_subscriptions_owner_id_provider",
          "fk_subscriptions_owner",
          "ck_subscriptions_plan",
          "ck_subscriptions_status",
          "ck_subscriptions_provider",
          "ck_subscriptions_provider_subscription_id",
          "ck_subscriptions_lifetime",
          "ck_subscriptions_recurring_period",
          "ck_subscriptions_grace_status",
          "ck_subscriptions_grace_bounds",
          "ck_subscriptions_pending_plan",
          "ck_subscriptions_cancelled",
          "ck_subscriptions_revoked",
          "ck_subscriptions_refunded",
          "ck_subscriptions_superseded",
          "ck_subscriptions_terminal_auto_renew",
          "ck_subscriptions_lifetime_status",
          "pk_subscription_transactions",
          "fk_subscription_transactions_owner",
          "fk_subscription_transactions_subscription_owner",
          "ck_subscription_transactions_provider",
          "ck_subscription_transactions_origin",
          "ck_subscription_transactions_event_type",
          "ck_subscription_transactions_status",
          "ck_subscription_transactions_provider_event",
          "ck_subscription_transactions_provider_transaction_id",
          "ck_subscription_transactions_fingerprint",
          "ck_subscription_transactions_subscription_required",
          "ck_subscription_transactions_amount_currency",
          "ck_subscription_transactions_amount_non_negative",
          "ck_subscription_transactions_currency",
          "ck_subscriptions_replaces_not_self",
          "ck_subscriptions_replaces_lifetime",
          "fk_subscriptions_replaces_owner",
          "fk_subscription_transactions_original",
          "ck_subscription_transactions_original_provider_transaction_id",
          "pk_subscription_purchase_requests",
          "uq_subscription_purchase_requests_owner_request",
          "fk_subscription_purchase_requests_owner",
          "fk_subscription_purchase_requests_subscription_owner",
          "ck_subscription_transactions_applied_payment_coverage",
          "pk_devices",
          "uq_devices_owner_id",
          "fk_devices_owner",
          "ck_devices_platform",
          "ck_devices_display_name",
          "ck_devices_credential_digest",
          "ck_devices_revoked_after_registered",
          "fk_sessions_owner_device",
          "pk_device_selection_tokens",
          "uq_device_selection_tokens_digest",
          "fk_device_selection_tokens_owner",
          "ck_device_selection_tokens_digest",
          "ck_device_selection_tokens_platform",
          "ck_device_selection_tokens_display_name",
          "ck_words_language_pair",
          "ck_words_normalized_word",
          "pk_word_senses",
          "uq_word_senses_word_position",
          "fk_word_senses_word",
          "ck_word_senses_position",
          "ck_word_senses_meaning_not_blank",
          "pk_word_lexical_relations",
          "uq_word_lexical_relations_sense_slot",
          "fk_word_lexical_relations_sense",
          "ck_word_lexical_relations_type",
          "ck_word_lexical_relations_side",
          "ck_word_lexical_relations_position",
          "ck_word_lexical_relations_text_not_blank",
          "pk_word_examples",
          "uq_word_examples_sense_position",
          "fk_word_examples_sense",
          "ck_word_examples_position",
          "ck_word_examples_sentence_not_blank",
          "pk_account_language_pairs",
          "fk_account_language_pairs_owner",
          "ck_account_language_pairs_pair",
          "ck_account_language_pairs_lock",
          "uq_words_owner_normalized_pair");

  private static final Set<String> REQUIRED_INDEXES =
      Set.of(
          "pk_accounts",
          "uq_accounts_email",
          "pk_sessions",
          "uq_sessions_token_digest",
          "pk_words",
          "idx_words_owner_updated",
          "pk_plans",
          "uq_plans_owner_client_plan",
          "pk_plan_events",
          "uq_plan_events_plan_position",
          "pk_usage_daily",
          "uq_usage_daily_owner_date",
          "pk_subscriptions",
          "uq_subscriptions_owner_id_provider",
          "uq_subscriptions_owner_occupying",
          "uq_subscriptions_provider_subscription",
          "idx_subscriptions_owner_started",
          "pk_subscription_transactions",
          "uq_subscription_transactions_provider_event",
          "idx_subscription_transactions_subscription_recorded",
          "idx_subscription_transactions_owner_recorded",
          "idx_subscription_transactions_provider_transaction",
          "idx_subscription_transactions_original",
          "pk_subscription_purchase_requests",
          "uq_subscription_purchase_requests_owner_request",
          "idx_subscription_purchase_requests_owner_status",
          "uq_subscription_transactions_applied_charge",
          "uq_subscription_transactions_applied_refund",
          "idx_subscription_transactions_paid_coverage",
          "pk_devices",
          "uq_devices_owner_id",
          "uq_devices_owner_active_installation",
          "idx_devices_owner_revoked",
          "idx_sessions_device_id",
          "pk_device_selection_tokens",
          "uq_device_selection_tokens_digest",
          "idx_device_selection_tokens_owner",
          "uq_words_owner_normalized_pair",
          "idx_words_owner_deleted_updated",
          "idx_words_deleted_at",
          "pk_word_senses",
          "uq_word_senses_word_position",
          "pk_word_lexical_relations",
          "uq_word_lexical_relations_sense_slot",
          "pk_word_examples",
          "uq_word_examples_sense_position",
          "pk_account_language_pairs");

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired DataSource dataSource;

  @Autowired Flyway flyway;

  @Test
  void emptyDatabaseAppliesTwentyOneSuccessfulMigrations() {
    MigrationInfo[] applied = flyway.info().applied();
    assertThat(applied).hasSize(40);
    assertThat(applied)
        .extracting(info -> info.getVersion().getVersion())
        .containsExactly(
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16",
            "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28", "29", "30",
            "31", "32", "33", "34", "35", "36", "37", "38", "39", "40");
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
            "V9__create_indexes.sql",
            "V10__create_subscriptions.sql",
            "V11__create_subscription_transactions.sql",
            "V12__create_subscription_indexes.sql",
            "V13__strengthen_subscription_integrity.sql",
            "V14__subscription_lifecycle_integrity.sql",
            "V15__strengthen_subscription_financial_integrity.sql",
            "V16__associate_payment_coverage_and_purchase_attempts.sql",
            "V17__derive_coverage_from_payment_periods.sql",
            "V18__drop_accounts_premium.sql",
            "V19__create_subscription_renewal_requests.sql",
            "V20__create_devices_and_bind_sessions.sql",
            "V21__multilingual_vocabulary_and_recycle_bin.sql",
            "V22__consolidate_vocabulary_schema.sql",
            "V23__lock_free_language_pair_selection.sql",
            "V24__distinguish_unknown_renewal_outcomes.sql",
            "V25__vocabulary_content_revision.sql",
            "V26__ai_shared_dictionary.sql",
            "V27__dictionary_current_version_ownership.sql",
            "V28__ai_reliability_provenance_and_revision.sql",
            "V29__learning_progress_and_flashcards.sql",
            "V30__learning_ownership_and_eligibility.sql",
            "V31__learning_assessment_replay_and_history.sql",
            "V32__durable_spaced_learning_rounds.sql",
            "V33__adaptive_learning_selection.sql",
            "V34__long_term_memory_retention.sql",
            "V35__learning_round_scope_watermark.sql",
            "V36__learning_lifecycle_and_reactivation.sql",
            "V37__learning_delivery_snapshot.sql",
            "V38__learning_history_interaction_integrity.sql",
            "V39__retention_timezone_correction.sql",
            "V40__learning_unselected_round_pick.sql");
    assertThat(applied).allMatch(info -> info.getState() == MigrationState.SUCCESS);
  }

  @Test
  void expectedTablesConstraintsAndIndexesExist() throws Exception {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      assertThat(queryStrings(statement, tablesSql())).containsAll(APPLICATION_TABLES);
      assertThat(queryStrings(statement, constraintsSql())).containsAll(REQUIRED_CONSTRAINTS);
      assertThat(queryStrings(statement, constraintsSql()))
          .doesNotContain("uq_subscriptions_owner_id");
      assertThat(queryStrings(statement, indexesSql())).containsAll(REQUIRED_INDEXES);
      assertThat(queryStrings(statement, indexesSql())).doesNotContain("uq_subscriptions_owner_id");
      assertThat(queryStrings(statement, planEventWordForeignKeysSql())).isEmpty();
      assertThat(
              queryStrings(
                  statement,
                  """
                  select column_name
                  from information_schema.columns
                  where table_schema = 'public' and table_name = 'accounts'
                  """))
          .doesNotContain("premium");
      try (ResultSet subscriptions = statement.executeQuery("select count(*) from subscriptions")) {
        assertThat(subscriptions.next()).isTrue();
        assertThat(subscriptions.getInt(1)).isZero();
      }
      try (ResultSet history =
          statement.executeQuery("select count(*) from subscription_transactions")) {
        assertThat(history.next()).isTrue();
        assertThat(history.getInt(1)).isZero();
      }
      try (ResultSet money =
          statement.executeQuery(
              """
              select numeric_precision, numeric_scale
              from information_schema.columns
              where table_schema = 'public'
                and table_name = 'subscription_transactions'
                and column_name = 'amount'
              """)) {
        assertThat(money.next()).isTrue();
        assertThat(money.getInt("numeric_precision")).isEqualTo(19);
        assertThat(money.getInt("numeric_scale")).isEqualTo(4);
      }
      try (ResultSet fingerprint =
          statement.executeQuery(
              """
              select character_maximum_length
              from information_schema.columns
              where table_schema = 'public'
                and table_name = 'subscription_transactions'
                and column_name = 'event_fingerprint'
              """)) {
        assertThat(fingerprint.next()).isTrue();
        assertThat(fingerprint.getInt(1)).isEqualTo(64);
      }
      try (ResultSet currency =
          statement.executeQuery(
              """
              select character_maximum_length
              from information_schema.columns
              where table_schema = 'public'
                and table_name = 'subscription_transactions'
                and column_name = 'currency'
              """)) {
        assertThat(currency.next()).isTrue();
        assertThat(currency.getInt(1)).isEqualTo(3);
      }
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
    assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("40");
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
      assertThat(restartedFlyway.info().applied()).hasSize(40);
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
