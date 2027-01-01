package life.awordlater.ai.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class DictionaryReportRepository {

  private final JdbcTemplate jdbc;

  public DictionaryReportRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public boolean insert(
      UUID entryId,
      UUID versionId,
      UUID reporterId,
      String category,
      String description,
      Instant now) {
    int inserted =
        jdbc.update(
            """
            insert into shared_dictionary_reports(
                id, dictionary_entry_id, content_version_id, reporter_id,
                category, description, status, created_at)
            values (?, ?, ?, ?, ?, ?, 'OPEN', ?)
            on conflict (reporter_id, content_version_id, category) do nothing
            """,
            UUID.randomUUID(),
            entryId,
            versionId,
            reporterId,
            category,
            description,
            Timestamp.from(now));
    return inserted == 1;
  }
}
