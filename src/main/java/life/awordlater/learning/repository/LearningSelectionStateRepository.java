package life.awordlater.learning.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.learning.policy.WeightedCategorySelector;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LearningSelectionStateRepository {

  private final JdbcTemplate jdbc;

  public LearningSelectionStateRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Optional<StateRow> find(UUID ownerId) {
    return jdbc
        .query(
            """
            select profile, current_failed, current_review, current_new, current_retention,
                   recent_assessment_count, recent_success_count, selection_algorithm_version
            from learning_selection_state
            where owner_id = ?
            for update
            """,
            (rs, row) ->
                new StateRow(
                    rs.getString("profile"),
                    new WeightedCategorySelector.State(
                        rs.getInt("current_failed"),
                        rs.getInt("current_review"),
                        rs.getInt("current_new"),
                        rs.getInt("current_retention")),
                    rs.getInt("recent_assessment_count"),
                    rs.getInt("recent_success_count"),
                    rs.getString("selection_algorithm_version")),
            ownerId)
        .stream()
        .findFirst();
  }

  public void upsert(
      UUID ownerId,
      String profile,
      WeightedCategorySelector.State state,
      int recentAssessments,
      int recentSuccesses,
      String version,
      Instant now) {
    jdbc.update(
        """
        insert into learning_selection_state(
            owner_id, profile, current_failed, current_review, current_new, current_retention,
            recent_assessment_count, recent_success_count, selection_algorithm_version,
            updated_at, version)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
        on conflict (owner_id) do update set
            profile = excluded.profile,
            current_failed = excluded.current_failed,
            current_review = excluded.current_review,
            current_new = excluded.current_new,
            current_retention = excluded.current_retention,
            recent_assessment_count = excluded.recent_assessment_count,
            recent_success_count = excluded.recent_success_count,
            selection_algorithm_version = excluded.selection_algorithm_version,
            updated_at = excluded.updated_at,
            version = learning_selection_state.version + 1
        """,
        ownerId,
        profile,
        state.failed(),
        state.review(),
        state.newWords(),
        state.retention(),
        recentAssessments,
        recentSuccesses,
        version,
        Timestamp.from(now));
  }

  public RecentWindow recentWindow(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select
          count(*) as assessments,
          coalesce(sum(case when outcome = 'REMEMBERED' then 1 else 0 end), 0) as successes
        from (
          select outcome
          from learning_history
          where owner_id = ?
            and outcome_source = 'SELF_ASSESSMENT'
          order by occurred_at desc, id desc
          limit 50
        ) recent
        """,
        (rs, row) -> new RecentWindow(rs.getInt("assessments"), rs.getInt("successes")),
        ownerId);
  }

  public record StateRow(
      String profile,
      WeightedCategorySelector.State state,
      int recentAssessmentCount,
      int recentSuccessCount,
      String selectionAlgorithmVersion) {}

  public record RecentWindow(int assessments, int successes) {}
}
