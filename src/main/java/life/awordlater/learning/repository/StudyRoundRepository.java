package life.awordlater.learning.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class StudyRoundRepository {

  private final JdbcTemplate jdbc;

  public StudyRoundRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Optional<RoundRow> find(UUID ownerId, String mode) {
    return jdbc
        .query(
            """
            select round_id, started_at, synced_at, previous_word_id,
                   scope_premium, scope_selection_required, scope_source_language, scope_target_language,
                   synced_eligibility_revision
            from learning_study_rounds
            where owner_id = ? and mode = ?
            for update
            """,
            (rs, row) ->
                new RoundRow(
                    rs.getObject("round_id", UUID.class),
                    rs.getTimestamp("started_at").toInstant(),
                    rs.getTimestamp("synced_at").toInstant(),
                    rs.getObject("previous_word_id", UUID.class),
                    (Boolean) rs.getObject("scope_premium"),
                    (Boolean) rs.getObject("scope_selection_required"),
                    rs.getString("scope_source_language"),
                    rs.getString("scope_target_language"),
                    rs.getLong("synced_eligibility_revision")),
            ownerId,
            mode)
        .stream()
        .findFirst();
  }

  public RoundRow start(UUID ownerId, String mode, Instant now) {
    UUID roundId = UUID.randomUUID();
    jdbc.update("delete from learning_study_rounds where owner_id = ? and mode = ?", ownerId, mode);
    jdbc.update(
        """
        insert into learning_study_rounds(
            owner_id, mode, round_id, started_at, synced_at, previous_word_id,
            synced_eligibility_revision)
        values (?, ?, ?, ?, ?, null, 0)
        """,
        ownerId,
        mode,
        roundId,
        Timestamp.from(now),
        Timestamp.from(Instant.EPOCH));
    return new RoundRow(roundId, now, Instant.EPOCH, null, null, null, null, null, 0);
  }

  public void markSynced(
      UUID ownerId,
      String mode,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target,
      long eligibilityRevision) {
    jdbc.update(
        """
        update learning_study_rounds
        set synced_at = ?,
            scope_premium = ?,
            scope_selection_required = ?,
            scope_source_language = ?,
            scope_target_language = ?,
            synced_eligibility_revision = ?
        where owner_id = ? and mode = ?
        """,
        Timestamp.from(now),
        premium,
        selectionRequired,
        source,
        target,
        eligibilityRevision,
        ownerId,
        mode);
  }

  public boolean scopeChanged(
      RoundRow round, boolean premium, boolean selectionRequired, String source, String target) {
    if (round.scopePremium() == null) {
      return true;
    }
    return round.scopePremium() != premium
        || Boolean.TRUE.equals(round.scopeSelectionRequired()) != selectionRequired
        || !java.util.Objects.equals(round.scopeSource(), source)
        || !java.util.Objects.equals(round.scopeTarget(), target);
  }

  public void markSelected(UUID roundId, UUID wordId, Instant now) {
    jdbc.update(
        """
        update learning_study_round_words
        set selected_at = ?
        where round_id = ? and word_id = ? and selected_at is null
        """,
        Timestamp.from(now),
        roundId,
        wordId);
  }

  public void releaseAssessed(UUID ownerId, String mode, UUID wordId) {
    jdbc.update(
        """
        update learning_study_round_words c
        set selected_at = null
        from learning_study_rounds r
        where r.owner_id = ?
          and r.mode = ?
          and c.round_id = r.round_id
          and c.word_id = ?
        """,
        ownerId,
        mode,
        wordId);
  }

  public void rememberPrevious(UUID ownerId, String mode, UUID wordId) {
    jdbc.update(
        "update learning_study_rounds set previous_word_id = ? where owner_id = ? and mode = ?",
        wordId,
        ownerId,
        mode);
  }

  public record RoundRow(
      UUID roundId,
      Instant startedAt,
      Instant syncedAt,
      UUID previousWordId,
      Boolean scopePremium,
      Boolean scopeSelectionRequired,
      String scopeSource,
      String scopeTarget,
      long syncedEligibilityRevision) {}
}
