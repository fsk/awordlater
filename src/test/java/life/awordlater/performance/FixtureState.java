package life.awordlater.performance;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

final class FixtureState {

  private final JdbcTemplate jdbc;

  FixtureState(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  Set<UUID> planIds(UUID ownerId) {
    return new HashSet<>(
        jdbc.query(
            "select id from plans where owner_id = ?",
            (rs, row) -> rs.getObject(1, UUID.class),
            ownerId));
  }

  Set<UUID> wordIds(UUID ownerId) {
    return new HashSet<>(
        jdbc.query(
            "select id from words where owner_id = ?",
            (rs, row) -> rs.getObject(1, UUID.class),
            ownerId));
  }

  List<UsageRow> usage(UUID ownerId) {
    return jdbc.query(
        """
        select usage_date, addition_count, reminder_count
        from usage_daily
        where owner_id = ?
        """,
        (rs, row) ->
            new UsageRow(
                rs.getDate("usage_date").toLocalDate(),
                rs.getInt("addition_count"),
                rs.getInt("reminder_count")),
        ownerId);
  }

  void restorePlans(UUID ownerId, Set<UUID> keep) {
    List<UUID> current =
        jdbc.query(
            "select id from plans where owner_id = ?",
            (rs, row) -> rs.getObject(1, UUID.class),
            ownerId);
    for (UUID planId : current) {
      if (!keep.contains(planId)) {
        jdbc.update("delete from plan_events where plan_id = ?", planId);
        jdbc.update("delete from plans where id = ?", planId);
      }
    }
  }

  void restoreWords(UUID ownerId, Set<UUID> keep) {
    List<UUID> current =
        jdbc.query(
            "select id from words where owner_id = ?",
            (rs, row) -> rs.getObject(1, UUID.class),
            ownerId);
    for (UUID wordId : current) {
      if (!keep.contains(wordId)) {
        jdbc.update("delete from word_meanings where word_id = ?", wordId);
        jdbc.update("delete from word_synonyms where word_id = ?", wordId);
        jdbc.update("delete from words where id = ?", wordId);
      }
    }
  }

  void restoreUsage(UUID ownerId, List<UsageRow> snapshot) {
    jdbc.update("delete from usage_daily where owner_id = ?", ownerId);
    for (UsageRow row : snapshot) {
      jdbc.update(
          """
          insert into usage_daily(
              id, owner_id, usage_date, addition_count, reminder_count, created_at, updated_at)
          values (gen_random_uuid(), ?, ?, ?, ?, now(), now())
          """,
          ownerId,
          row.day(),
          row.additions(),
          row.reminders());
    }
  }

  int planCount(UUID ownerId, UUID clientPlanId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from plans where owner_id = ? and client_plan_id = ?",
            Integer.class,
            ownerId,
            clientPlanId);
    return count == null ? 0 : count;
  }

  int eventCount(UUID ownerId, UUID clientPlanId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*)
            from plan_events event
            join plans plan on plan.id = event.plan_id
            where plan.owner_id = ? and plan.client_plan_id = ?
            """,
            Integer.class,
            ownerId,
            clientPlanId);
    return count == null ? 0 : count;
  }

  int reminderTotal(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select coalesce(sum(reminder_count), 0) from usage_daily where owner_id = ?",
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  record UsageRow(java.time.LocalDate day, int additions, int reminders) {}
}
