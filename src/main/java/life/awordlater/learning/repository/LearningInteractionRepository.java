package life.awordlater.learning.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LearningInteractionRepository {

  private final JdbcTemplate jdbc;

  public LearningInteractionRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Optional<InteractionRow> findByRequest(UUID ownerId, UUID requestId) {
    return jdbc
        .query(
            """
            select id, owner_id, request_id, word_id, mode, delivered_at, assessed_at, assessment,
                   content_revision, purpose, snapshot_remembered_count, snapshot_not_remembered_count,
                   snapshot_learned, snapshot_learned_suggested, snapshot_next_review_at, snapshot_purpose,
                   delivered_next_review_at, learning_revision, delivery_verified
            from learning_interactions
            where owner_id = ? and request_id = ?
            """,
            this::map,
            ownerId,
            requestId)
        .stream()
        .findFirst();
  }

  public Optional<InteractionRow> findOwned(UUID ownerId, UUID interactionId) {
    return jdbc
        .query(
            """
            select id, owner_id, request_id, word_id, mode, delivered_at, assessed_at, assessment,
                   content_revision, purpose, snapshot_remembered_count, snapshot_not_remembered_count,
                   snapshot_learned, snapshot_learned_suggested, snapshot_next_review_at, snapshot_purpose,
                   delivered_next_review_at, learning_revision, delivery_verified
            from learning_interactions
            where owner_id = ? and id = ?
            for update
            """,
            this::map,
            ownerId,
            interactionId)
        .stream()
        .findFirst();
  }

  public boolean insert(
      UUID id,
      UUID ownerId,
      UUID requestId,
      UUID wordId,
      String mode,
      Instant deliveredAt,
      long contentRevision,
      String purpose,
      Instant deliveredNextReviewAt,
      long learningRevision) {
    return jdbc.update(
            """
            insert into learning_interactions(
                id, owner_id, request_id, word_id, mode, delivered_at, content_revision, purpose,
                delivered_next_review_at, learning_revision, delivery_verified)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, true)
            on conflict (owner_id, request_id) do nothing
            """,
            id,
            ownerId,
            requestId,
            wordId,
            mode,
            Timestamp.from(deliveredAt),
            contentRevision,
            purpose,
            deliveredNextReviewAt == null ? null : Timestamp.from(deliveredNextReviewAt),
            learningRevision)
        == 1;
  }

  public boolean assess(UUID interactionId, String assessment, Instant assessedAt) {
    return jdbc.update(
            """
            update learning_interactions
            set assessment = ?, assessed_at = ?
            where id = ? and assessment is null
            """,
            assessment,
            Timestamp.from(assessedAt),
            interactionId)
        == 1;
  }

  public void storeSnapshot(
      UUID interactionId,
      int remembered,
      int forgotten,
      boolean learned,
      boolean suggested,
      Instant nextReviewAt,
      String purpose,
      String schedulingVersion,
      String selectionVersion) {
    jdbc.update(
        """
        update learning_interactions
        set snapshot_remembered_count = ?,
            snapshot_not_remembered_count = ?,
            snapshot_learned = ?,
            snapshot_learned_suggested = ?,
            snapshot_next_review_at = ?,
            snapshot_purpose = ?,
            scheduling_algorithm_version = ?,
            selection_algorithm_version = ?
        where id = ?
        """,
        remembered,
        forgotten,
        learned,
        suggested,
        nextReviewAt == null ? null : Timestamp.from(nextReviewAt),
        purpose,
        schedulingVersion,
        selectionVersion,
        interactionId);
  }

  public boolean laterAssessmentExists(
      UUID ownerId, UUID wordId, Instant deliveredAt, UUID interactionId) {
    Boolean exists =
        jdbc.queryForObject(
            """
            select exists(
              select 1 from learning_interactions
              where owner_id = ?
                and word_id = ?
                and id <> ?
                and assessed_at is not null
                and assessed_at >= ?
            )
            """,
            Boolean.class,
            ownerId,
            wordId,
            interactionId,
            Timestamp.from(deliveredAt));
    return Boolean.TRUE.equals(exists);
  }

  private InteractionRow map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
    Timestamp assessed = rs.getTimestamp("assessed_at");
    Timestamp next = rs.getTimestamp("snapshot_next_review_at");
    Timestamp deliveredNext = rs.getTimestamp("delivered_next_review_at");
    Boolean learned = (Boolean) rs.getObject("snapshot_learned");
    Boolean suggested = (Boolean) rs.getObject("snapshot_learned_suggested");
    Integer remembered = (Integer) rs.getObject("snapshot_remembered_count");
    Integer forgotten = (Integer) rs.getObject("snapshot_not_remembered_count");
    return new InteractionRow(
        rs.getObject("id", UUID.class),
        rs.getObject("owner_id", UUID.class),
        rs.getObject("request_id", UUID.class),
        rs.getObject("word_id", UUID.class),
        rs.getString("mode"),
        rs.getTimestamp("delivered_at").toInstant(),
        assessed == null ? null : assessed.toInstant(),
        rs.getString("assessment"),
        rs.getLong("content_revision"),
        rs.getString("purpose"),
        remembered,
        forgotten,
        learned,
        suggested,
        next == null ? null : next.toInstant(),
        rs.getString("snapshot_purpose"),
        deliveredNext == null ? null : deliveredNext.toInstant(),
        rs.getLong("learning_revision"),
        rs.getBoolean("delivery_verified"));
  }

  public record InteractionRow(
      UUID id,
      UUID ownerId,
      UUID requestId,
      UUID wordId,
      String mode,
      Instant deliveredAt,
      Instant assessedAt,
      String assessment,
      long contentRevision,
      String purpose,
      Integer snapshotRememberedCount,
      Integer snapshotNotRememberedCount,
      Boolean snapshotLearned,
      Boolean snapshotLearnedSuggested,
      Instant snapshotNextReviewAt,
      String snapshotPurpose,
      Instant deliveredNextReviewAt,
      long learningRevision,
      boolean deliveryVerified) {}
}
