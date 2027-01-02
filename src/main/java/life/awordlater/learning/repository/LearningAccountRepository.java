package life.awordlater.learning.repository;

import java.time.ZoneId;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LearningAccountRepository {

  private final JdbcTemplate jdbc;

  public LearningAccountRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public ZoneId zone(UUID ownerId) {
    String zone =
        jdbc.queryForObject("select time_zone from accounts where id = ?", String.class, ownerId);
    return ZoneId.of(zone);
  }
}
