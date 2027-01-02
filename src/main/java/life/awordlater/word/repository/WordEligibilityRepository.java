package life.awordlater.word.repository;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class WordEligibilityRepository {

  private final JdbcTemplate jdbc;

  public WordEligibilityRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public long bump(UUID ownerId) {
    jdbc.update(
        """
        insert into word_eligibility_state(owner_id, revision)
        values (?, 1)
        on conflict (owner_id) do update
          set revision = word_eligibility_state.revision + 1
        """,
        ownerId);
    return current(ownerId);
  }

  public long current(UUID ownerId) {
    return jdbc
        .query(
            "select revision from word_eligibility_state where owner_id = ?",
            (rs, row) -> rs.getLong("revision"),
            ownerId)
        .stream()
        .findFirst()
        .orElse(0L);
  }
}
