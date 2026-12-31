package life.awordlater.performance;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

final class DatasetGenerator {

  private final JdbcTemplate jdbc;

  DatasetGenerator(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  Map<String, Object> generate(DatasetSpec spec) {
    long started = System.nanoTime();
    truncate();
    insertOrdinaryAccounts(spec);
    if (spec.hasExtraPremiumDictionary()) {
      insertExtraPremiumAccount();
    }
    insertPremiumCoverage(spec);
    insertSessions(spec);
    insertWords(spec);
    insertMeanings();
    insertSynonyms();
    insertPlans(spec);
    insertPlanEvents();
    insertUsage();
    jdbc.execute("analyze");
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("dataset", spec.id);
    result.put("generationMs", (System.nanoTime() - started) / 1_000_000.0);
    result.put("accounts", count("accounts"));
    result.put("sessions", count("sessions"));
    result.put("words", count("words"));
    result.put("wordMeanings", count("word_meanings"));
    result.put("wordSynonyms", count("word_synonyms"));
    result.put("plans", count("plans"));
    result.put("planEvents", count("plan_events"));
    result.put("usageDaily", count("usage_daily"));
    return result;
  }

  void truncate() {
    jdbc.execute(
        """
        truncate table subscription_transactions, subscriptions, plan_events, plans,
          word_synonyms, word_meanings, words, usage_daily, sessions, accounts
          restart identity cascade
        """);
  }

  private void insertOrdinaryAccounts(DatasetSpec spec) {
    jdbc.update(
        """
        insert into accounts(
            id, email, password_hash, time_zone, created_at, updated_at, version)
        select
            ('10000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
            'user' || g || '@example.org',
            'benchmark-hash',
            case g % 4
              when 0 then 'UTC'
              when 1 then 'Europe/Istanbul'
              when 2 then 'America/New_York'
              else 'Asia/Tokyo'
            end,
            timestamptz '2026-01-01 00:00:00+00' + (g || ' hours')::interval,
            timestamptz '2026-01-01 00:00:00+00' + (g || ' hours')::interval,
            0
        from generate_series(1, ?) g
        """,
        spec.ordinaryAccounts);
  }

  private void insertExtraPremiumAccount() {
    jdbc.update(
        """
        insert into accounts(
            id, email, password_hash, time_zone, created_at, updated_at, version)
        values (
            '10000000-0000-4000-8000-00000000ffff'::uuid,
            'heavy-premium@example.org',
            'benchmark-hash',
            'UTC',
            timestamptz '2025-12-01 00:00:00+00',
            timestamptz '2025-12-01 00:00:00+00',
            0)
        """);
  }

  private void insertPremiumCoverage(DatasetSpec spec) {
    jdbc.update(
        """
        insert into subscriptions(
            id, owner_id, plan, status, provider, provider_subscription_id,
            started_at, expires_at, auto_renew_enabled, billing_anchor_at,
            current_period_start, created_at, updated_at, version)
        select
            ('20000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
            ('10000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
            'MONTHLY',
            'ACTIVE',
            'MOCK',
            'ps-bench-' || g,
            timestamptz '2020-01-01 00:00:00+00',
            timestamptz '2030-01-01 00:00:00+00',
            true,
            timestamptz '2020-01-01 00:00:00+00',
            timestamptz '2020-01-01 00:00:00+00',
            timestamptz '2020-01-01 00:00:00+00',
            timestamptz '2020-01-01 00:00:00+00',
            0
        from generate_series(1, ?) g
        where g % 5 = 0
        """,
        spec.ordinaryAccounts);
    if (spec.hasExtraPremiumDictionary()) {
      jdbc.update(
          """
          insert into subscriptions(
              id, owner_id, plan, status, provider, provider_subscription_id,
              started_at, expires_at, auto_renew_enabled, billing_anchor_at,
              current_period_start, created_at, updated_at, version)
          values (
              '20000000-0000-4000-8000-00000000ffff'::uuid,
              '10000000-0000-4000-8000-00000000ffff'::uuid,
              'MONTHLY',
              'ACTIVE',
              'MOCK',
              'ps-bench-heavy',
              timestamptz '2020-01-01 00:00:00+00',
              timestamptz '2030-01-01 00:00:00+00',
              true,
              timestamptz '2020-01-01 00:00:00+00',
              timestamptz '2020-01-01 00:00:00+00',
              timestamptz '2020-01-01 00:00:00+00',
              timestamptz '2020-01-01 00:00:00+00',
              0)
          """);
    }
    jdbc.update(
        """
        insert into subscription_transactions(
            id, owner_id, subscription_id, provider, provider_event_id, provider_transaction_id,
            event_fingerprint, event_origin, event_type, status, amount, currency,
            occurred_at, recorded_at, coverage_start_at, coverage_end_at, purchased_plan,
            provider_subscription_id)
        select
            gen_random_uuid(),
            s.owner_id,
            s.id,
            'MOCK',
            'pe-' || s.provider_subscription_id,
            'pt-' || s.provider_subscription_id,
            repeat('a', 64),
            'PROVIDER',
            'PURCHASE_SUCCEEDED',
            'APPLIED',
            9.9900,
            'USD',
            s.started_at,
            s.started_at,
            s.started_at,
            s.expires_at,
            'MONTHLY',
            s.provider_subscription_id
        from subscriptions s
        """);
  }

  private void insertSessions(DatasetSpec spec) {
    jdbc.update(
        """
        insert into sessions(id, token_digest, owner_id, expires_at, created_at, updated_at)
        select
            ('20000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
            lpad(to_hex(g), 64, '0'),
            ('10000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
            timestamptz '2027-01-26 12:00:00+00',
            timestamptz '2026-12-27 12:00:00+00',
            timestamptz '2026-12-27 12:00:00+00'
        from generate_series(1, ?) g
        """,
        spec.ordinaryAccounts);
    jdbc.update(
        """
        insert into sessions(id, token_digest, owner_id, expires_at, created_at, updated_at)
        select
            ('20000000-0000-4000-8000-' || lpad(to_hex(100000 + g), 12, '0'))::uuid,
            lpad(to_hex(100000 + g), 64, 'a'),
            ('10000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
            timestamptz '2026-12-01 12:00:00+00',
            timestamptz '2026-11-01 12:00:00+00',
            timestamptz '2026-11-01 12:00:00+00'
        from generate_series(1, ?) g
        """,
        spec.ordinaryAccounts);
    if (spec.hasExtraPremiumDictionary()) {
      jdbc.update(
          """
          insert into sessions(id, token_digest, owner_id, expires_at, created_at, updated_at)
          values (
              '20000000-0000-4000-8000-00000000ffff'::uuid,
              lpad('f', 64, 'f'),
              '10000000-0000-4000-8000-00000000ffff'::uuid,
              timestamptz '2027-01-26 12:00:00+00',
              timestamptz '2026-12-27 12:00:00+00',
              timestamptz '2026-12-27 12:00:00+00')
          """);
    }
  }

  private void insertWords(DatasetSpec spec) {
    jdbc.update(
        """
        insert into words(
            id, owner_id, word, language, synonyms_specified, created_at, updated_at, version)
        select
            ('30000000-0000-4000-8000-' || lpad(to_hex(n), 12, '0'))::uuid,
            ('10000000-0000-4000-8000-' || lpad(to_hex(account_no), 12, '0'))::uuid,
            'word-' || n,
            case n % 4
              when 0 then 'en'
              when 1 then 'tr'
              when 2 then 'de'
              else null
            end,
            n % 3 <> 0,
            timestamptz '2026-06-01 00:00:00+00' + (n || ' seconds')::interval,
            timestamptz '2026-06-01 00:00:00+00' + (n || ' seconds')::interval,
            0
        from (
            select
                g as account_no,
                ((g - 1) * ? + w) as n
            from generate_series(1, ?) g
            cross join generate_series(1, ?) w
        ) generated
        """,
        spec.wordsPerOrdinaryAccount, spec.ordinaryAccounts, spec.wordsPerOrdinaryAccount);
    if (spec.hasExtraPremiumDictionary()) {
      jdbc.update(
          """
          insert into words(
              id, owner_id, word, language, synonyms_specified, created_at, updated_at, version)
          select
              ('30000000-0000-4000-8000-' || lpad(to_hex(10000000 + w), 12, '0'))::uuid,
              '10000000-0000-4000-8000-00000000ffff'::uuid,
              'heavy-' || w,
              case w % 4
                when 0 then 'en'
                when 1 then 'tr'
                when 2 then 'fr'
                else null
              end,
              w % 3 <> 0,
              timestamptz '2026-07-01 00:00:00+00' + (w || ' seconds')::interval,
              timestamptz '2026-07-01 00:00:00+00' + (w || ' seconds')::interval,
              0
          from generate_series(1, ?) w
          """,
          spec.extraPremiumWords);
    }
  }

  private void insertMeanings() {
    jdbc.update(
        """
        insert into word_meanings(word_id, position, meaning)
        select id, 0, 'meaning-a-' || word
        from words
        """);
    jdbc.update(
        """
        insert into word_meanings(word_id, position, meaning)
        select id, 1, 'meaning-b-' || word
        from words
        where (('x' || substr(replace(id::text, '-', ''), 1, 8))::bit(32)::int % 2) = 0
        """);
  }

  private void insertSynonyms() {
    jdbc.update(
        """
        insert into word_synonyms(word_id, position, synonym)
        select id, 0, 'syn-a-' || word
        from words
        where synonyms_specified
        """);
    jdbc.update(
        """
        insert into word_synonyms(word_id, position, synonym)
        select id, 1, 'syn-b-' || word
        from words
        where synonyms_specified
          and (('x' || substr(replace(id::text, '-', ''), 1, 8))::bit(32)::int % 2) = 0
        """);
  }

  private void insertPlans(DatasetSpec spec) {
    jdbc.update(
        """
        insert into plans(
            id, owner_id, client_plan_id, start_at, minutes, reminder_count, created_at, updated_at)
        select
            ('40000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
            ('10000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
            ('41000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
            timestamptz '2026-12-27 12:02:00+00',
            case g % 4
              when 0 then 12
              when 1 then 30
              when 2 then 60
              else 120
            end,
            case g % 4
              when 0 then 1
              when 1 then 5
              when 2 then 10
              else 12
            end,
            timestamptz '2026-12-20 12:00:00+00',
            timestamptz '2026-12-20 12:00:00+00'
        from generate_series(1, ?) g
        """,
        spec.ordinaryAccounts);
  }

  private void insertPlanEvents() {
    jdbc.update(
        """
        insert into plan_events(id, plan_id, word_id, scheduled_at, position)
        select
            ('50000000-0000-4000-8000-' || lpad(to_hex(row_number() over ()), 12, '0'))::uuid,
            plan.id,
            word.id,
            plan.start_at + ((event_no - 1) || ' minutes')::interval,
            event_no - 1
        from plans plan
        join generate_series(1, 12) event_no on event_no <= plan.reminder_count
        join lateral (
            select words.id
            from words
            where words.owner_id = plan.owner_id
            order by words.updated_at desc
            offset (event_no - 1)
            limit 1
        ) word on true
        """);
  }

  private void insertUsage() {
    jdbc.update(
        """
        insert into usage_daily(
            id, owner_id, usage_date, addition_count, reminder_count, created_at, updated_at)
        select
            ('60000000-0000-4000-8000-' || lpad(to_hex(row_number() over ()), 12, '0'))::uuid,
            account.id,
            date '2026-12-27' - day_offset,
            (day_offset + 1) % 11,
            (day_offset * 2) % 11,
            timestamptz '2026-12-20 12:00:00+00',
            timestamptz '2026-12-20 12:00:00+00'
        from accounts account
        cross join generate_series(0, 6) day_offset
        """);
  }

  private int count(String table) {
    Integer value = jdbc.queryForObject("select count(*) from " + table, Integer.class);
    return value == null ? 0 : value;
  }
}
