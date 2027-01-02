package life.awordlater.learning.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LearningSelectionRepository {

  static final String ELIGIBLE =
      """
      w.owner_id = ?
        and w.deleted_at is null
        and w.learned_at is null
        and (
          ? = true
          or (
            ? = false
            and (
              (
                ?::varchar is not null
                and w.source_language = ?
                and w.target_language = ?
              )
              or (
                ?::varchar is null
                and not exists (
                  select 1 from words other
                  where other.owner_id = w.owner_id
                    and other.deleted_at is null
                    and (
                      other.source_language <> w.source_language
                      or other.target_language <> w.target_language
                    )
                )
              )
            )
          )
        )
      """;

  static final String RETENTION_ELIGIBLE =
      """
      w.owner_id = ?
        and w.deleted_at is null
        and w.learned_at is not null
        and (
          ? = true
          or (
            ? = false
            and (
              (
                ?::varchar is not null
                and w.source_language = ?
                and w.target_language = ?
              )
              or (
                ?::varchar is null
                and not exists (
                  select 1 from words other
                  where other.owner_id = w.owner_id
                    and other.deleted_at is null
                    and (
                      other.source_language <> w.source_language
                      or other.target_language <> w.target_language
                    )
                )
              )
            )
          )
        )
      """;

  private final JdbcTemplate jdbc;

  public LearningSelectionRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public int eligibleCount(
      UUID ownerId, boolean premium, boolean selectionRequired, String source, String target) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from words w where " + ELIGIBLE,
            Integer.class,
            eligibilityArgs(ownerId, premium, selectionRequired, source, target));
    return count == null ? 0 : count;
  }

  public int activeCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ? and deleted_at is null",
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  public int recycledCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ? and deleted_at is not null",
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  public int learnedActiveCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from words
            where owner_id = ? and deleted_at is null and learned_at is not null
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  public boolean establishedProgress(UUID ownerId) {
    Boolean exists =
        jdbc.queryForObject(
            "select exists(select 1 from learning_progress where owner_id = ?)",
            Boolean.class,
            ownerId);
    return Boolean.TRUE.equals(exists);
  }

  public void insertEligibleRoundWords(
      UUID ownerId,
      UUID roundId,
      Instant syncedAt,
      boolean includeRetention,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    insertStandard(ownerId, roundId, syncedAt, premium, selectionRequired, source, target);
    if (includeRetention) {
      insertRetention(ownerId, roundId, syncedAt, premium, selectionRequired, source, target);
    }
  }

  private void insertStandard(
      UUID ownerId,
      UUID roundId,
      Instant syncedAt,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[4 + eligibility.length];
    args[0] = roundId;
    args[1] = ownerId;
    System.arraycopy(eligibility, 0, args, 2, eligibility.length);
    args[args.length - 2] = Timestamp.from(syncedAt);
    args[args.length - 1] = roundId;
    jdbc.update(
        """
        insert into learning_study_round_words(
            round_id, owner_id, word_id, selection_key, selected_at)
        select ?, ?, w.id, (floor(random() * 9223372036854775807))::bigint, null
        from words w
        where
        """
            + ELIGIBLE
            + """
              and w.eligibility_changed_at >= ?
              and not exists (
                select 1 from learning_study_round_words existing
                where existing.round_id = ? and existing.word_id = w.id
              )
            on conflict (round_id, word_id) do nothing
            """,
        args);
  }

  private void insertRetention(
      UUID ownerId,
      UUID roundId,
      Instant syncedAt,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[4 + eligibility.length];
    args[0] = roundId;
    args[1] = ownerId;
    System.arraycopy(eligibility, 0, args, 2, eligibility.length);
    args[args.length - 2] = Timestamp.from(syncedAt);
    args[args.length - 1] = roundId;
    jdbc.update(
        """
        insert into learning_study_round_words(
            round_id, owner_id, word_id, selection_key, selected_at)
        select ?, ?, w.id, (floor(random() * 9223372036854775807))::bigint, null
        from words w
        where
        """
            + RETENTION_ELIGIBLE
            + """
              and w.eligibility_changed_at >= ?
              and not exists (
                select 1 from learning_study_round_words existing
                where existing.round_id = ? and existing.word_id = w.id
              )
            on conflict (round_id, word_id) do nothing
            """,
        args);
  }

  public Optional<UUID> pickRandom(
      UUID roundId,
      UUID ownerId,
      UUID previousWordId,
      boolean avoidPrevious,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[3 + eligibility.length];
    args[0] = roundId;
    args[1] = avoidPrevious;
    args[2] = previousWordId;
    System.arraycopy(eligibility, 0, args, 3, eligibility.length);
    List<UUID> picked =
        jdbc.query(
            """
            select c.word_id
            from learning_study_round_words c
            where c.round_id = ?
              and c.selected_at is null
              and (? = false or c.word_id <> ?)
              and exists (
                select 1 from words w
                where w.id = c.word_id
                  and
            """
                + ELIGIBLE
                + """
                offset 0
              )
            order by c.selection_key, c.word_id
            limit 1
            for update of c skip locked
            """,
            (rs, row) -> rs.getObject("word_id", UUID.class),
            args);
    if (picked.isEmpty() && avoidPrevious) {
      return pickRandom(
          roundId, ownerId, previousWordId, false, premium, selectionRequired, source, target);
    }
    return picked.stream().findFirst();
  }

  public int unselectedSpacedEligible(
      UUID roundId,
      UUID ownerId,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[1 + eligibility.length + eligibility.length];
    args[0] = roundId;
    System.arraycopy(eligibility, 0, args, 1, eligibility.length);
    System.arraycopy(eligibility, 0, args, 1 + eligibility.length, eligibility.length);
    Integer count =
        jdbc.queryForObject(
            """
            select count(*)
            from learning_study_round_words c
            where c.round_id = ?
              and c.selected_at is null
              and (
                exists (
                  select 1 from words w
                  where w.id = c.word_id
                    and
            """
                + ELIGIBLE
                + """
                  offset 0
                )
                or exists (
                  select 1 from words w
                  where w.id = c.word_id
                    and
            """
                + RETENTION_ELIGIBLE
                + """
                  offset 0
                )
              )
            """,
            Integer.class,
            args);
    return count == null ? 0 : count;
  }

  public int unselectedEligible(
      UUID roundId,
      UUID ownerId,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[1 + eligibility.length];
    args[0] = roundId;
    System.arraycopy(eligibility, 0, args, 1, eligibility.length);
    Integer count =
        jdbc.queryForObject(
            """
            select count(*)
            from learning_study_round_words c
            where c.round_id = ?
              and c.selected_at is null
              and exists (
                select 1 from words w
                where w.id = c.word_id
                  and
            """
                + ELIGIBLE
                + """
                offset 0
              )""",
            Integer.class,
            args);
    return count == null ? 0 : count;
  }

  public boolean hasFailedRetry(
      UUID roundId,
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    return existsDue(
        """
        select exists(
          select 1
          from learning_study_round_words c
          join learning_progress p on p.word_id = c.word_id
          join words w on w.id = c.word_id
          where c.round_id = ?
            and c.selected_at is null
            and p.owner_id = ?
            and p.scheduled_kind = 'FAILED_RETRY'
            and p.next_review_at <= ?
            and
        """
            + ELIGIBLE
            + ")",
        roundId,
        ownerId,
        now,
        premium,
        selectionRequired,
        source,
        target);
  }

  public boolean hasDueReview(
      UUID roundId,
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    return existsDue(
        """
        select exists(
          select 1
          from learning_study_round_words c
          join learning_progress p on p.word_id = c.word_id
          join words w on w.id = c.word_id
          where c.round_id = ?
            and c.selected_at is null
            and p.owner_id = ?
            and p.scheduled_kind = 'REVIEW'
            and p.next_review_at <= ?
            and
        """
            + ELIGIBLE
            + ")",
        roundId,
        ownerId,
        now,
        premium,
        selectionRequired,
        source,
        target);
  }

  public boolean hasNewWord(
      UUID roundId,
      UUID ownerId,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[1 + eligibility.length];
    args[0] = roundId;
    System.arraycopy(eligibility, 0, args, 1, eligibility.length);
    Boolean exists =
        jdbc.queryForObject(
            """
            select exists(
              select 1
              from learning_study_round_words c
              join words w on w.id = c.word_id
              left join learning_progress p on p.word_id = w.id
              where c.round_id = ?
                and c.selected_at is null
                and p.word_id is null
                and
            """
                + ELIGIBLE
                + ")",
            Boolean.class,
            args);
    return Boolean.TRUE.equals(exists);
  }

  public boolean hasRetention(
      UUID roundId,
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[3 + eligibility.length];
    args[0] = roundId;
    args[1] = ownerId;
    args[2] = Timestamp.from(now);
    System.arraycopy(eligibility, 0, args, 3, eligibility.length);
    Boolean exists =
        jdbc.queryForObject(
            """
            select exists(
              select 1
              from learning_study_round_words c
              join words w on w.id = c.word_id
              join learning_retention r on r.word_id = w.id
              where c.round_id = ?
                and c.selected_at is null
                and r.owner_id = ?
                and r.active = true
                and r.next_retention_at <= ?
                and
            """
                + RETENTION_ELIGIBLE
                + ")",
            Boolean.class,
            args);
    return Boolean.TRUE.equals(exists);
  }

  public Optional<DueWord> pickFailed(
      UUID roundId,
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    return pickDue(
        """
        select p.word_id, p.next_review_at
        from learning_study_round_words c
        join learning_progress p on p.word_id = c.word_id
        join words w on w.id = c.word_id
        where c.round_id = ?
          and c.selected_at is null
          and p.owner_id = ?
          and p.scheduled_kind = 'FAILED_RETRY'
          and p.next_review_at <= ?
          and
        """
            + ELIGIBLE
            + """
            order by p.next_review_at, p.word_id
            limit 1
            for update of c skip locked
            """,
        roundId,
        ownerId,
        now,
        premium,
        selectionRequired,
        source,
        target,
        "FAILED_RETRY");
  }

  public Optional<DueWord> pickDueReview(
      UUID roundId,
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    return pickDue(
        """
        select p.word_id, p.next_review_at
        from learning_study_round_words c
        join learning_progress p on p.word_id = c.word_id
        join words w on w.id = c.word_id
        where c.round_id = ?
          and c.selected_at is null
          and p.owner_id = ?
          and p.scheduled_kind = 'REVIEW'
          and p.next_review_at <= ?
          and
        """
            + ELIGIBLE
            + """
            order by p.next_review_at, p.word_id
            limit 1
            for update of c skip locked
            """,
        roundId,
        ownerId,
        now,
        premium,
        selectionRequired,
        source,
        target,
        "DUE_REVIEW");
  }

  public Optional<DueWord> pickNew(
      UUID roundId,
      UUID ownerId,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[1 + eligibility.length];
    args[0] = roundId;
    System.arraycopy(eligibility, 0, args, 1, eligibility.length);
    List<DueWord> fresh =
        jdbc.query(
            """
            select w.id as word_id, w.created_at as next_review_at
            from learning_study_round_words c
            join words w on w.id = c.word_id
            left join learning_progress p on p.word_id = w.id
            where c.round_id = ?
              and c.selected_at is null
              and p.word_id is null
              and
            """
                + ELIGIBLE
                + """
            order by c.selection_key, w.id
            limit 1
            for update of c skip locked
            """,
            (rs, row) ->
                new DueWord(
                    rs.getObject("word_id", UUID.class),
                    rs.getTimestamp("next_review_at").toInstant(),
                    "NEW_WORD"),
            args);
    return fresh.stream().findFirst();
  }

  public Optional<DueWord> pickRetention(
      UUID roundId,
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[3 + eligibility.length];
    args[0] = roundId;
    args[1] = ownerId;
    args[2] = Timestamp.from(now);
    System.arraycopy(eligibility, 0, args, 3, eligibility.length);
    List<DueWord> due =
        jdbc.query(
            """
            select w.id as word_id, r.next_retention_at
            from learning_study_round_words c
            join words w on w.id = c.word_id
            join learning_retention r on r.word_id = w.id
            where c.round_id = ?
              and c.selected_at is null
              and r.owner_id = ?
              and r.active = true
              and r.next_retention_at <= ?
              and
            """
                + RETENTION_ELIGIBLE
                + """
            order by r.next_retention_at, w.id
            limit 1
            for update of c skip locked
            """,
            (rs, row) ->
                new DueWord(
                    rs.getObject("word_id", UUID.class),
                    rs.getTimestamp("next_retention_at").toInstant(),
                    "RETENTION_REVIEW"),
            args);
    return due.stream().findFirst();
  }

  public Optional<Instant> earliestNextReview(
      UUID ownerId, boolean premium, boolean selectionRequired, String source, String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[1 + eligibility.length];
    args[0] = ownerId;
    System.arraycopy(eligibility, 0, args, 1, eligibility.length);
    List<Instant> reviews =
        jdbc.query(
            """
            select min(p.next_review_at) as next_review_at
            from learning_progress p
            join words w on w.id = p.word_id
            where p.owner_id = ?
              and
            """
                + ELIGIBLE,
            (rs, row) -> {
              Timestamp timestamp = rs.getTimestamp("next_review_at");
              return timestamp == null ? null : timestamp.toInstant();
            },
            args);
    List<Instant> retention =
        jdbc.query(
            """
            select min(r.next_retention_at) as next_review_at
            from learning_retention r
            join words w on w.id = r.word_id
            where r.owner_id = ?
              and r.active = true
              and
            """
                + RETENTION_ELIGIBLE,
            (rs, row) -> {
              Timestamp timestamp = rs.getTimestamp("next_review_at");
              return timestamp == null ? null : timestamp.toInstant();
            },
            args);
    Instant review = reviews.stream().filter(value -> value != null).findFirst().orElse(null);
    Instant retain = retention.stream().filter(value -> value != null).findFirst().orElse(null);
    if (review == null) {
      return Optional.ofNullable(retain);
    }
    if (retain == null || review.isBefore(retain)) {
      return Optional.of(review);
    }
    return Optional.of(retain);
  }

  public int dueCount(
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] dueArgs = new Object[2 + eligibility.length];
    dueArgs[0] = ownerId;
    dueArgs[1] = Timestamp.from(now);
    System.arraycopy(eligibility, 0, dueArgs, 2, eligibility.length);
    Integer due =
        jdbc.queryForObject(
            """
            select count(*)
            from learning_progress p
            join words w on w.id = p.word_id
            where p.owner_id = ?
              and p.next_review_at <= ?
              and
            """
                + ELIGIBLE,
            Integer.class,
            dueArgs);
    Integer fresh =
        jdbc.queryForObject(
            """
            select count(*)
            from words w
            left join learning_progress p on p.word_id = w.id
            where p.word_id is null
              and
            """
                + ELIGIBLE,
            Integer.class,
            eligibility);
    Integer retention =
        jdbc.queryForObject(
            """
            select count(*)
            from learning_retention r
            join words w on w.id = r.word_id
            where r.owner_id = ?
              and r.active = true
              and r.next_retention_at <= ?
              and
            """
                + RETENTION_ELIGIBLE,
            Integer.class,
            dueArgs);
    return (due == null ? 0 : due)
        + (fresh == null ? 0 : fresh)
        + (retention == null ? 0 : retention);
  }

  public int dueReviewCount(
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] dueArgs = new Object[2 + eligibility.length];
    dueArgs[0] = ownerId;
    dueArgs[1] = Timestamp.from(now);
    System.arraycopy(eligibility, 0, dueArgs, 2, eligibility.length);
    Integer due =
        jdbc.queryForObject(
            """
            select count(*)
            from learning_progress p
            join words w on w.id = p.word_id
            where p.owner_id = ?
              and p.scheduled_kind = 'REVIEW'
              and p.next_review_at <= ?
              and
            """
                + ELIGIBLE,
            Integer.class,
            dueArgs);
    Integer retention =
        jdbc.queryForObject(
            """
            select count(*)
            from learning_retention r
            join words w on w.id = r.word_id
            where r.owner_id = ?
              and r.active = true
              and r.next_retention_at <= ?
              and
            """
                + RETENTION_ELIGIBLE,
            Integer.class,
            dueArgs);
    return (due == null ? 0 : due) + (retention == null ? 0 : retention);
  }

  static Object[] eligibilityArgs(
      UUID ownerId, boolean premium, boolean selectionRequired, String source, String target) {
    return new Object[] {ownerId, premium, selectionRequired, source, source, target, source};
  }

  private boolean existsDue(
      String sql,
      UUID roundId,
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[3 + eligibility.length];
    args[0] = roundId;
    args[1] = ownerId;
    args[2] = Timestamp.from(now);
    System.arraycopy(eligibility, 0, args, 3, eligibility.length);
    Boolean exists = jdbc.queryForObject(sql, Boolean.class, args);
    return Boolean.TRUE.equals(exists);
  }

  private Optional<DueWord> pickDue(
      String sql,
      UUID roundId,
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target,
      String reason) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[3 + eligibility.length];
    args[0] = roundId;
    args[1] = ownerId;
    args[2] = Timestamp.from(now);
    System.arraycopy(eligibility, 0, args, 3, eligibility.length);
    List<DueWord> due =
        jdbc.query(
            sql,
            (rs, row) ->
                new DueWord(
                    rs.getObject("word_id", UUID.class),
                    rs.getTimestamp("next_review_at").toInstant(),
                    reason),
            args);
    return due.stream().findFirst();
  }

  public record DueWord(UUID wordId, Instant nextReviewAt, String reason) {}
}
