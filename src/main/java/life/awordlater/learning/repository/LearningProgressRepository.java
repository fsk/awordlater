package life.awordlater.learning.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LearningProgressRepository {

  private final JdbcTemplate jdbc;

  public LearningProgressRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Optional<ProgressRow> find(UUID wordId) {
    return jdbc
        .query(
            """
            select word_id, owner_id, recall_level, remembered_count, not_remembered_count,
                   last_studied_at, last_outcome, next_review_at, algorithm_version, scheduled_kind,
                   reactivation_pending
            from learning_progress where word_id = ?
            for update
            """,
            this::map,
            wordId)
        .stream()
        .findFirst();
  }

  public Optional<ProgressRow> findOwned(UUID ownerId, UUID wordId) {
    return jdbc
        .query(
            """
            select word_id, owner_id, recall_level, remembered_count, not_remembered_count,
                   last_studied_at, last_outcome, next_review_at, algorithm_version, scheduled_kind,
                   reactivation_pending
            from learning_progress where word_id = ? and owner_id = ?
            """,
            this::map,
            wordId,
            ownerId)
        .stream()
        .findFirst();
  }

  public void upsert(
      UUID wordId,
      UUID ownerId,
      int recallLevel,
      int remembered,
      int notRemembered,
      Instant studiedAt,
      String outcome,
      Instant nextReviewAt,
      String algorithmVersion,
      String scheduledKind,
      Instant now) {
    upsert(
        wordId,
        ownerId,
        recallLevel,
        remembered,
        notRemembered,
        studiedAt,
        outcome,
        nextReviewAt,
        algorithmVersion,
        scheduledKind,
        false,
        now);
  }

  public void upsert(
      UUID wordId,
      UUID ownerId,
      int recallLevel,
      int remembered,
      int notRemembered,
      Instant studiedAt,
      String outcome,
      Instant nextReviewAt,
      String algorithmVersion,
      String scheduledKind,
      boolean reactivationPending,
      Instant now) {
    jdbc.update(
        """
        insert into learning_progress(
            word_id, owner_id, recall_level, remembered_count, not_remembered_count,
            last_studied_at, last_outcome, next_review_at, algorithm_version, scheduled_kind,
            reactivation_pending, created_at, updated_at, version)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
        on conflict (word_id) do update set
            recall_level = excluded.recall_level,
            remembered_count = excluded.remembered_count,
            not_remembered_count = excluded.not_remembered_count,
            last_studied_at = excluded.last_studied_at,
            last_outcome = excluded.last_outcome,
            next_review_at = excluded.next_review_at,
            algorithm_version = excluded.algorithm_version,
            scheduled_kind = excluded.scheduled_kind,
            reactivation_pending = excluded.reactivation_pending,
            updated_at = excluded.updated_at,
            version = learning_progress.version + 1
        """,
        wordId,
        ownerId,
        recallLevel,
        remembered,
        notRemembered,
        studiedAt == null ? null : Timestamp.from(studiedAt),
        outcome,
        nextReviewAt == null ? null : Timestamp.from(nextReviewAt),
        algorithmVersion,
        scheduledKind,
        reactivationPending,
        Timestamp.from(now),
        Timestamp.from(now));
  }

  public void markReactivation(UUID wordId, UUID ownerId, Instant now) {
    jdbc.update(
        """
        insert into learning_progress(
            word_id, owner_id, recall_level, remembered_count, not_remembered_count,
            last_studied_at, last_outcome, next_review_at, algorithm_version, scheduled_kind,
            reactivation_pending, created_at, updated_at, version)
        values (?, ?, 0, 0, 0, null, null, null, '1', 'REACTIVATION', true, ?, ?, 0)
        on conflict (word_id) do update set
            scheduled_kind = 'REACTIVATION',
            reactivation_pending = true,
            next_review_at = null,
            updated_at = excluded.updated_at,
            version = learning_progress.version + 1
        """,
        wordId,
        ownerId,
        Timestamp.from(now),
        Timestamp.from(now));
  }

  public void insertHistory(
      UUID id,
      UUID ownerId,
      UUID wordId,
      UUID interactionId,
      String mode,
      String outcome,
      String source,
      Instant occurredAt,
      LocalDate localDate,
      Long contentRevision) {
    insertHistory(
        id,
        ownerId,
        wordId,
        interactionId,
        mode,
        outcome,
        source,
        occurredAt,
        localDate,
        contentRevision,
        null,
        null,
        null);
  }

  public void insertHistory(
      UUID id,
      UUID ownerId,
      UUID wordId,
      UUID interactionId,
      String mode,
      String outcome,
      String source,
      Instant occurredAt,
      LocalDate localDate,
      Long contentRevision,
      String schedulingVersion,
      String selectionVersion,
      String retentionVersion) {
    jdbc.update(
        """
        insert into learning_history(
            id, owner_id, word_id, interaction_id, mode, outcome, outcome_source,
            occurred_at, local_date, content_revision, scheduling_algorithm_version,
            selection_algorithm_version, retention_algorithm_version)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        id,
        ownerId,
        wordId,
        interactionId,
        mode,
        outcome,
        source,
        Timestamp.from(occurredAt),
        localDate,
        contentRevision,
        schedulingVersion,
        selectionVersion,
        retentionVersion);
  }

  public List<HistoryRow> history(UUID ownerId, int limit, int offset) {
    return jdbc.query(
        """
        select id, word_id, interaction_id, mode, outcome, outcome_source, occurred_at, local_date
        from learning_history
        where owner_id = ?
        order by occurred_at desc, id desc
        limit ? offset ?
        """,
        (rs, row) ->
            new HistoryRow(
                rs.getObject("id", UUID.class),
                rs.getObject("word_id", UUID.class),
                rs.getObject("interaction_id", UUID.class),
                rs.getString("mode"),
                rs.getString("outcome"),
                rs.getString("outcome_source"),
                rs.getTimestamp("occurred_at").toInstant(),
                rs.getDate("local_date").toLocalDate()),
        ownerId,
        limit,
        offset);
  }

  public boolean recordObjectiveDay(UUID ownerId, UUID wordId, LocalDate day, Instant now) {
    int inserted =
        jdbc.update(
            """
            insert into learning_objective_days(owner_id, word_id, local_date, recorded_at)
            values (?, ?, ?, ?)
            on conflict (owner_id, word_id, local_date) do nothing
            """,
            ownerId,
            wordId,
            day,
            Timestamp.from(now));
    return inserted == 1;
  }

  public int objectiveDays(UUID ownerId, UUID wordId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from learning_objective_days
            where owner_id = ? and word_id = ?
            """,
            Integer.class,
            ownerId,
            wordId);
    return count == null ? 0 : count;
  }

  public Stats stats(UUID ownerId) {
    return jdbc.queryForObject(
        """
        select
          coalesce(sum(remembered_count), 0) as remembered,
          coalesce(sum(not_remembered_count), 0) as forgotten,
          max(last_studied_at) as last_studied
        from learning_progress
        where owner_id = ?
        """,
        (rs, row) ->
            new Stats(
                rs.getInt("remembered"),
                rs.getInt("forgotten"),
                rs.getTimestamp("last_studied") == null
                    ? null
                    : rs.getTimestamp("last_studied").toInstant()),
        ownerId);
  }

  public int learnedCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ? and deleted_at is null and learned_at is not null",
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private ProgressRow map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
    Timestamp studied = rs.getTimestamp("last_studied_at");
    Timestamp next = rs.getTimestamp("next_review_at");
    return new ProgressRow(
        rs.getObject("word_id", UUID.class),
        rs.getObject("owner_id", UUID.class),
        rs.getInt("recall_level"),
        rs.getInt("remembered_count"),
        rs.getInt("not_remembered_count"),
        studied == null ? null : studied.toInstant(),
        rs.getString("last_outcome"),
        next == null ? null : next.toInstant(),
        rs.getString("algorithm_version"),
        rs.getString("scheduled_kind"),
        rs.getBoolean("reactivation_pending"));
  }

  public record ProgressRow(
      UUID wordId,
      UUID ownerId,
      int recallLevel,
      int rememberedCount,
      int notRememberedCount,
      Instant lastStudiedAt,
      String lastOutcome,
      Instant nextReviewAt,
      String algorithmVersion,
      String scheduledKind,
      boolean reactivationPending) {}

  public record HistoryRow(
      UUID id,
      UUID wordId,
      UUID interactionId,
      String mode,
      String outcome,
      String outcomeSource,
      Instant occurredAt,
      LocalDate localDate) {}

  public record Stats(int remembered, int notRemembered, Instant lastStudiedAt) {}
}
