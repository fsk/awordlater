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
            select id, owner_id, request_id, word_id, mode, delivered_at, assessed_at, assessment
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
            select id, owner_id, request_id, word_id, mode, delivered_at, assessed_at, assessment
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

  public void insert(
      UUID id, UUID ownerId, UUID requestId, UUID wordId, String mode, Instant deliveredAt) {
    jdbc.update(
        """
        insert into learning_interactions(
            id, owner_id, request_id, word_id, mode, delivered_at)
        values (?, ?, ?, ?, ?, ?)
        """,
        id,
        ownerId,
        requestId,
        wordId,
        mode,
        Timestamp.from(deliveredAt));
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

  private InteractionRow map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
    Timestamp assessed = rs.getTimestamp("assessed_at");
    return new InteractionRow(
        rs.getObject("id", UUID.class),
        rs.getObject("owner_id", UUID.class),
        rs.getObject("request_id", UUID.class),
        rs.getObject("word_id", UUID.class),
        rs.getString("mode"),
        rs.getTimestamp("delivered_at").toInstant(),
        assessed == null ? null : assessed.toInstant(),
        rs.getString("assessment"));
  }

  public record InteractionRow(
      UUID id,
      UUID ownerId,
      UUID requestId,
      UUID wordId,
      String mode,
      Instant deliveredAt,
      Instant assessedAt,
      String assessment) {}
}
