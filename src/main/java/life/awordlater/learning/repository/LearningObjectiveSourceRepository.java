package life.awordlater.learning.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LearningObjectiveSourceRepository {

  private final JdbcTemplate jdbc;

  public LearningObjectiveSourceRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public boolean insert(UUID ownerId, String sourceType, UUID sourceId, UUID wordId, Instant now) {
    try {
      jdbc.update(
          """
          insert into learning_objective_sources(
              owner_id, source_type, source_id, word_id, recorded_at)
          values (?, ?, ?, ?, ?)
          """,
          ownerId,
          sourceType,
          sourceId,
          wordId,
          Timestamp.from(now));
      return true;
    } catch (DataIntegrityViolationException exception) {
      return false;
    }
  }
}
