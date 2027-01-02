package life.awordlater.learning.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LearningRetentionRepository {

  private final JdbcTemplate jdbc;

  public LearningRetentionRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Optional<RetentionRow> find(UUID wordId) {
    return jdbc
        .query(
            """
            select word_id, owner_id, retention_stage, next_retention_at, last_retention_at,
                   retention_algorithm_version, active
            from learning_retention
            where word_id = ?
            for update
            """,
            this::map,
            wordId)
        .stream()
        .findFirst();
  }

  public void upsert(
      UUID wordId,
      UUID ownerId,
      int stage,
      Instant nextRetentionAt,
      Instant lastRetentionAt,
      String version,
      boolean active,
      Instant now) {
    jdbc.update(
        """
        insert into learning_retention(
            word_id, owner_id, retention_stage, next_retention_at, last_retention_at,
            retention_algorithm_version, active, created_at, updated_at, version)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
        on conflict (word_id) do update set
            retention_stage = excluded.retention_stage,
            next_retention_at = excluded.next_retention_at,
            last_retention_at = excluded.last_retention_at,
            retention_algorithm_version = excluded.retention_algorithm_version,
            active = excluded.active,
            updated_at = excluded.updated_at,
            version = learning_retention.version + 1
        """,
        wordId,
        ownerId,
        stage,
        nextRetentionAt == null ? null : Timestamp.from(nextRetentionAt),
        lastRetentionAt == null ? null : Timestamp.from(lastRetentionAt),
        version,
        active,
        Timestamp.from(now),
        Timestamp.from(now));
  }

  public void deactivate(UUID wordId, Instant now) {
    jdbc.update(
        """
        update learning_retention
        set active = false, updated_at = ?, version = version + 1
        where word_id = ?
        """,
        Timestamp.from(now),
        wordId);
  }

  private RetentionRow map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
    Timestamp next = rs.getTimestamp("next_retention_at");
    Timestamp last = rs.getTimestamp("last_retention_at");
    return new RetentionRow(
        rs.getObject("word_id", UUID.class),
        rs.getObject("owner_id", UUID.class),
        rs.getInt("retention_stage"),
        next == null ? null : next.toInstant(),
        last == null ? null : last.toInstant(),
        rs.getString("retention_algorithm_version"),
        rs.getBoolean("active"));
  }

  public record RetentionRow(
      UUID wordId,
      UUID ownerId,
      int stage,
      Instant nextRetentionAt,
      Instant lastRetentionAt,
      String algorithmVersion,
      boolean active) {}
}
