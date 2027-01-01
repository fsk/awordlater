package life.awordlater.learning.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class RandomCycleRepository {

  private final JdbcTemplate jdbc;

  public RandomCycleRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Optional<CycleRow> find(UUID ownerId) {
    return jdbc
        .query(
            """
            select cycle_id, started_at, previous_word_id
            from learning_random_cycles where owner_id = ?
            for update
            """,
            (rs, row) ->
                new CycleRow(
                    rs.getObject("cycle_id", UUID.class),
                    rs.getTimestamp("started_at").toInstant(),
                    rs.getObject("previous_word_id", UUID.class)),
            ownerId)
        .stream()
        .findFirst();
  }

  public CycleRow start(UUID ownerId, Instant now) {
    UUID cycleId = UUID.randomUUID();
    jdbc.update("delete from learning_random_cycles where owner_id = ?", ownerId);
    jdbc.update(
        """
        insert into learning_random_cycles(owner_id, cycle_id, started_at, previous_word_id)
        values (?, ?, ?, null)
        """,
        ownerId,
        cycleId,
        Timestamp.from(now));
    return new CycleRow(cycleId, now, null);
  }

  public void markSelected(UUID cycleId, UUID wordId, Instant now) {
    jdbc.update(
        """
        update learning_random_cycle_words
        set selected_at = ?
        where cycle_id = ? and word_id = ? and selected_at is null
        """,
        Timestamp.from(now),
        cycleId,
        wordId);
  }

  public void rememberPrevious(UUID ownerId, UUID wordId) {
    jdbc.update(
        "update learning_random_cycles set previous_word_id = ? where owner_id = ?",
        wordId,
        ownerId);
  }

  public record CycleRow(UUID cycleId, Instant startedAt, UUID previousWordId) {}
}
