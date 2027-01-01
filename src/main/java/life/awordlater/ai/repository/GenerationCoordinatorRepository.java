package life.awordlater.ai.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.ai.model.DictionaryKey;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class GenerationCoordinatorRepository {

  private final JdbcTemplate jdbc;

  public GenerationCoordinatorRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Optional<GenerationLease> find(DictionaryKey key) {
    return jdbc
        .query(
            """
            select attempt_id, fencing_token, status, lease_until
            from shared_dictionary_generations
            where normalized_word = ? and source_language = ? and target_language = ?
            """,
            (rs, row) ->
                new GenerationLease(
                    rs.getObject("attempt_id", UUID.class),
                    rs.getLong("fencing_token"),
                    rs.getString("status"),
                    rs.getTimestamp("lease_until").toInstant()),
            key.normalizedWord(),
            key.sourceLanguage(),
            key.targetLanguage())
        .stream()
        .findFirst();
  }

  public Optional<GenerationLease> tryAcquire(
      DictionaryKey key, UUID attemptId, Instant now, Instant leaseUntil) {
    jdbc.update(
        """
        insert into shared_dictionary_generations(
            id, normalized_word, source_language, target_language, attempt_id,
            fencing_token, status, lease_until, created_at, updated_at)
        values (?, ?, ?, ?, ?, 1, 'OWNED', ?, ?, ?)
        on conflict (normalized_word, source_language, target_language) do nothing
        """,
        UUID.randomUUID(),
        key.normalizedWord(),
        key.sourceLanguage(),
        key.targetLanguage(),
        attemptId,
        Timestamp.from(leaseUntil),
        Timestamp.from(now),
        Timestamp.from(now));
    int taken =
        jdbc.update(
            """
            update shared_dictionary_generations
            set attempt_id = ?, fencing_token = fencing_token + 1, status = 'OWNED',
                lease_until = ?, updated_at = ?
            where normalized_word = ? and source_language = ? and target_language = ?
              and (status <> 'OWNED' or lease_until <= ?)
              and attempt_id <> ?
            """,
            attemptId,
            Timestamp.from(leaseUntil),
            Timestamp.from(now),
            key.normalizedWord(),
            key.sourceLanguage(),
            key.targetLanguage(),
            Timestamp.from(now),
            attemptId);
    Optional<GenerationLease> current = find(key);
    if (current.isPresent()
        && current.get().attemptId().equals(attemptId)
        && "OWNED".equals(current.get().status())) {
      return current;
    }
    if (taken == 1) {
      return find(key);
    }
    List<GenerationLease> owned =
        jdbc.query(
            """
            select attempt_id, fencing_token, status, lease_until
            from shared_dictionary_generations
            where normalized_word = ? and source_language = ? and target_language = ?
              and attempt_id = ? and status = 'OWNED'
            """,
            (rs, row) ->
                new GenerationLease(
                    rs.getObject("attempt_id", UUID.class),
                    rs.getLong("fencing_token"),
                    rs.getString("status"),
                    rs.getTimestamp("lease_until").toInstant()),
            key.normalizedWord(),
            key.sourceLanguage(),
            key.targetLanguage(),
            attemptId);
    return owned.stream().findFirst();
  }

  public boolean complete(DictionaryKey key, UUID attemptId, long fencingToken, Instant now) {
    return jdbc.update(
            """
            update shared_dictionary_generations
            set status = 'COMPLETED', updated_at = ?
            where normalized_word = ? and source_language = ? and target_language = ?
              and attempt_id = ? and fencing_token = ? and status = 'OWNED'
              and lease_until > ?
            """,
            Timestamp.from(now),
            key.normalizedWord(),
            key.sourceLanguage(),
            key.targetLanguage(),
            attemptId,
            fencingToken,
            Timestamp.from(now))
        == 1;
  }

  public boolean renew(
      DictionaryKey key, UUID attemptId, long fencingToken, Instant now, Instant leaseUntil) {
    return jdbc.update(
            """
            update shared_dictionary_generations
            set lease_until = ?, updated_at = ?
            where normalized_word = ? and source_language = ? and target_language = ?
              and attempt_id = ? and fencing_token = ? and status = 'OWNED'
              and lease_until > ?
            """,
            Timestamp.from(leaseUntil),
            Timestamp.from(now),
            key.normalizedWord(),
            key.sourceLanguage(),
            key.targetLanguage(),
            attemptId,
            fencingToken,
            Timestamp.from(now))
        == 1;
  }

  public void fail(DictionaryKey key, UUID attemptId, long fencingToken, Instant now) {
    jdbc.update(
        """
        update shared_dictionary_generations
        set status = 'FAILED', updated_at = ?
        where normalized_word = ? and source_language = ? and target_language = ?
          and attempt_id = ? and fencing_token = ? and status = 'OWNED'
        """,
        Timestamp.from(now),
        key.normalizedWord(),
        key.sourceLanguage(),
        key.targetLanguage(),
        attemptId,
        fencingToken);
  }

  public record GenerationLease(
      UUID attemptId, long fencingToken, String status, Instant leaseUntil) {}
}
