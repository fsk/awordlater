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

  private static final String LANGUAGE_SCOPE =
      """
      and not exists (
        select 1 from words other
        where other.owner_id = w.owner_id
          and other.deleted_at is null
          and (
            other.source_language <> w.source_language
            or other.target_language <> w.target_language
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
            "select count(*) from words w where " + eligible(premium, selectionRequired, source),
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
      long syncedRevision,
      boolean includeAllEligible,
      boolean includeRetention,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    insertStandard(
        ownerId,
        roundId,
        syncedRevision,
        includeAllEligible,
        premium,
        selectionRequired,
        source,
        target);
    if (includeRetention) {
      insertRetention(
          ownerId,
          roundId,
          syncedRevision,
          includeAllEligible,
          premium,
          selectionRequired,
          source,
          target);
    }
  }

  private void insertStandard(
      UUID ownerId,
      UUID roundId,
      long syncedRevision,
      boolean includeAllEligible,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[5 + eligibility.length];
    args[0] = roundId;
    args[1] = ownerId;
    System.arraycopy(eligibility, 0, args, 2, eligibility.length);
    args[args.length - 3] = includeAllEligible;
    args[args.length - 2] = syncedRevision;
    args[args.length - 1] = roundId;
    jdbc.update(
        """
        insert into learning_study_round_words(
            round_id, owner_id, word_id, selection_key, selected_at)
        select ?, ?, w.id, (floor(random() * 9223372036854775807))::bigint, null
        from words w
        where
        """
            + eligible(premium, selectionRequired, source)
            + """
              and (? = true or w.eligibility_revision > ?)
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
      long syncedRevision,
      boolean includeAllEligible,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[5 + eligibility.length];
    args[0] = roundId;
    args[1] = ownerId;
    System.arraycopy(eligibility, 0, args, 2, eligibility.length);
    args[args.length - 3] = includeAllEligible;
    args[args.length - 2] = syncedRevision;
    args[args.length - 1] = roundId;
    jdbc.update(
        """
        insert into learning_study_round_words(
            round_id, owner_id, word_id, selection_key, selected_at)
        select ?, ?, w.id, (floor(random() * 9223372036854775807))::bigint, null
        from words w
        where
        """
            + retentionEligible(premium, selectionRequired, source)
            + """
              and (? = true or w.eligibility_revision > ?)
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
              and
            """
                + eligibleExists(premium, selectionRequired, source)
                + """
            order by c.selection_key, c.word_id
            limit 1
            for update skip locked
            """,
            (rs, row) -> rs.getObject("word_id", UUID.class),
            args);
    if (picked.isEmpty() && avoidPrevious) {
      return pickRandom(
          roundId, ownerId, previousWordId, false, premium, selectionRequired, source, target);
    }
    return picked.stream().findFirst();
  }

  public int unselectedCurrentlySelectable(
      UUID roundId,
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target,
      boolean includeRetention) {
    int count = 0;
    if (hasFailedRetry(roundId, ownerId, now, premium, selectionRequired, source, target)) {
      count++;
    }
    if (hasDueReview(roundId, ownerId, now, premium, selectionRequired, source, target)
        || hasReactivation(roundId, ownerId, premium, selectionRequired, source, target)) {
      count++;
    }
    if (hasNewWord(roundId, ownerId, premium, selectionRequired, source, target)) {
      count++;
    }
    if (includeRetention
        && hasRetention(roundId, ownerId, now, premium, selectionRequired, source, target)) {
      count++;
    }
    return count;
  }

  public boolean currentlySelectableAnywhere(
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target,
      boolean includeRetention) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] dueArgs = new Object[2 + eligibility.length];
    dueArgs[0] = ownerId;
    dueArgs[1] = Timestamp.from(now);
    System.arraycopy(eligibility, 0, dueArgs, 2, eligibility.length);
    if (exists(
        """
        select exists(
          select 1
          from learning_progress p
          join words w on w.id = p.word_id
          where p.owner_id = ?
            and p.reactivation_pending = false
            and p.next_review_at <= ?
            and
        """
            + eligible(premium, selectionRequired, source)
            + ")",
        dueArgs)) {
      return true;
    }
    if (exists(
        """
        select exists(
          select 1
          from learning_progress p
          join words w on w.id = p.word_id
          where p.owner_id = ?
            and p.reactivation_pending = true
            and
        """
            + eligible(premium, selectionRequired, source)
            + ")",
        concat(ownerId, eligibility))) {
      return true;
    }
    if (exists(
        """
        select exists(
          select 1
          from words w
          left join learning_progress p on p.word_id = w.id
          where p.word_id is null
            and
        """
            + eligible(premium, selectionRequired, source)
            + ")",
        eligibility)) {
      return true;
    }
    return includeRetention
        && exists(
            """
            select exists(
              select 1
              from learning_retention r
              join words w on w.id = r.word_id
              where r.owner_id = ?
                and r.active = true
                and r.next_retention_at <= ?
                and
            """
                + retentionEligible(premium, selectionRequired, source)
                + ")",
            dueArgs);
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
              and
            """
                + eligibleExists(premium, selectionRequired, source),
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
          where c.round_id = ?
            and c.selected_at is null
            and p.owner_id = ?
            and p.scheduled_kind = 'FAILED_RETRY'
            and p.next_review_at <= ?
            and
        """
            + eligibleExists(premium, selectionRequired, source)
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
          where c.round_id = ?
            and c.selected_at is null
            and p.owner_id = ?
            and p.scheduled_kind = 'REVIEW'
            and p.next_review_at <= ?
            and
        """
            + eligibleExists(premium, selectionRequired, source)
            + ")",
        roundId,
        ownerId,
        now,
        premium,
        selectionRequired,
        source,
        target);
  }

  public boolean hasReactivation(
      UUID roundId,
      UUID ownerId,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[2 + eligibility.length];
    args[0] = roundId;
    args[1] = ownerId;
    System.arraycopy(eligibility, 0, args, 2, eligibility.length);
    Boolean exists =
        jdbc.queryForObject(
            """
            select exists(
              select 1
              from learning_study_round_words c
              join learning_progress p on p.word_id = c.word_id
              where c.round_id = ?
                and c.selected_at is null
                and p.owner_id = ?
                and p.reactivation_pending = true
                and
            """
                + eligibleExists(premium, selectionRequired, source)
                + ")",
            Boolean.class,
            args);
    return Boolean.TRUE.equals(exists);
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
              left join learning_progress p on p.word_id = c.word_id
              where c.round_id = ?
                and c.selected_at is null
                and p.word_id is null
                and
            """
                + eligibleExists(premium, selectionRequired, source)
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
              join learning_retention r on r.word_id = c.word_id
              where c.round_id = ?
                and c.selected_at is null
                and r.owner_id = ?
                and r.active = true
                and r.next_retention_at <= ?
                and
            """
                + retentionEligibleExists(premium, selectionRequired, source)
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
        where c.round_id = ?
          and c.selected_at is null
          and p.owner_id = ?
          and p.scheduled_kind = 'FAILED_RETRY'
          and p.next_review_at <= ?
          and
        """
            + eligibleExists(premium, selectionRequired, source)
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
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[4 + eligibility.length];
    args[0] = roundId;
    args[1] = ownerId;
    args[2] = Timestamp.from(now);
    args[3] = ownerId;
    System.arraycopy(eligibility, 0, args, 4, eligibility.length);
    List<DueWord> due =
        jdbc.query(
            """
            select p.word_id,
                   case when p.reactivation_pending then null else p.next_review_at end as next_review_at
            from learning_study_round_words c
            join learning_progress p on p.word_id = c.word_id
            where c.round_id = ?
              and c.selected_at is null
              and p.owner_id = ?
              and (
                (p.scheduled_kind = 'REVIEW' and p.next_review_at <= ?)
                or (p.reactivation_pending = true and p.owner_id = ?)
              )
              and
            """
                + eligibleExists(premium, selectionRequired, source)
                + """
            order by p.next_review_at nulls first, p.word_id
            limit 1
            for update of c skip locked
            """,
            (rs, row) ->
                new DueWord(
                    rs.getObject("word_id", UUID.class),
                    instant(rs.getTimestamp("next_review_at")),
                    "DUE_REVIEW"),
            args);
    return due.stream().findFirst();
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
            select c.word_id
            from learning_study_round_words c
            left join learning_progress p on p.word_id = c.word_id
            where c.round_id = ?
              and c.selected_at is null
              and p.word_id is null
              and
            """
                + eligibleExists(premium, selectionRequired, source)
                + """
            order by c.selection_key, c.word_id
            limit 1
            for update of c skip locked
            """,
            (rs, row) -> new DueWord(rs.getObject("word_id", UUID.class), null, "NEW_WORD"),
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
            select c.word_id, r.next_retention_at
            from learning_study_round_words c
            join learning_retention r on r.word_id = c.word_id
            where c.round_id = ?
              and c.selected_at is null
              and r.owner_id = ?
              and r.active = true
              and r.next_retention_at <= ?
              and
            """
                + retentionEligibleExists(premium, selectionRequired, source)
                + """
            order by r.next_retention_at, c.word_id
            limit 1
            for update of c skip locked
            """,
            (rs, row) ->
                new DueWord(
                    rs.getObject("word_id", UUID.class),
                    instant(rs.getTimestamp("next_retention_at")),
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
              and p.reactivation_pending = false
              and
            """
                + eligible(premium, selectionRequired, source),
            (rs, row) -> instant(rs.getTimestamp("next_review_at")),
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
                + retentionEligible(premium, selectionRequired, source),
            (rs, row) -> instant(rs.getTimestamp("next_review_at")),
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
    return dueCount(ownerId, now, premium, selectionRequired, source, target, true);
  }

  public int dueCount(
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target,
      boolean includeRetention) {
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
              and p.reactivation_pending = false
              and p.next_review_at <= ?
              and
            """
                + eligible(premium, selectionRequired, source),
            Integer.class,
            dueArgs);
    Integer reactivation =
        jdbc.queryForObject(
            """
            select count(*)
            from learning_progress p
            join words w on w.id = p.word_id
            where p.owner_id = ?
              and p.reactivation_pending = true
              and
            """
                + eligible(premium, selectionRequired, source),
            Integer.class,
            concat(ownerId, eligibility));
    Integer fresh =
        jdbc.queryForObject(
            """
            select count(*)
            from words w
            left join learning_progress p on p.word_id = w.id
            where p.word_id is null
              and
            """
                + eligible(premium, selectionRequired, source),
            Integer.class,
            eligibility);
    int retention = 0;
    if (includeRetention) {
      Integer dueRetention =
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
                  + retentionEligible(premium, selectionRequired, source),
              Integer.class,
              dueArgs);
      retention = dueRetention == null ? 0 : dueRetention;
    }
    return (due == null ? 0 : due)
        + (reactivation == null ? 0 : reactivation)
        + (fresh == null ? 0 : fresh)
        + retention;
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
              and (
                (p.scheduled_kind = 'REVIEW' and p.next_review_at <= ?)
                or p.reactivation_pending = true
              )
              and
            """
                + eligible(premium, selectionRequired, source),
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
                + retentionEligible(premium, selectionRequired, source),
            Integer.class,
            dueArgs);
    return (due == null ? 0 : due) + (retention == null ? 0 : retention);
  }

  static String eligible(boolean premium, boolean selectionRequired, String source) {
    return access(premium, selectionRequired, source) + " and w.learned_at is null\n";
  }

  static String retentionEligible(boolean premium, boolean selectionRequired, String source) {
    return access(premium, selectionRequired, source) + " and w.learned_at is not null\n";
  }

  static String eligibleExists(boolean premium, boolean selectionRequired, String source) {
    return "exists (select 1 from words w where w.id = c.word_id and "
        + eligible(premium, selectionRequired, source)
        + ")\n";
  }

  static String retentionEligibleExists(boolean premium, boolean selectionRequired, String source) {
    return "exists (select 1 from words w where w.id = c.word_id and "
        + retentionEligible(premium, selectionRequired, source)
        + ")\n";
  }

  static Object[] eligibilityArgs(
      UUID ownerId, boolean premium, boolean selectionRequired, String source, String target) {
    if (premium || selectionRequired || source == null) {
      return new Object[] {ownerId};
    }
    return new Object[] {ownerId, source, target};
  }

  private static String access(boolean premium, boolean selectionRequired, String source) {
    String base = "w.owner_id = ? and w.deleted_at is null";
    if (premium) {
      return base;
    }
    if (selectionRequired) {
      return base + " and false";
    }
    if (source != null) {
      return base + " and w.source_language = ? and w.target_language = ?";
    }
    return base + " " + LANGUAGE_SCOPE;
  }

  private boolean exists(String sql, Object[] args) {
    Boolean value = jdbc.queryForObject(sql, Boolean.class, args);
    return Boolean.TRUE.equals(value);
  }

  private static Object[] concat(UUID ownerId, Object[] eligibility) {
    Object[] args = new Object[1 + eligibility.length];
    args[0] = ownerId;
    System.arraycopy(eligibility, 0, args, 1, eligibility.length);
    return args;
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
                    instant(rs.getTimestamp("next_review_at")),
                    reason),
            args);
    return due.stream().findFirst();
  }

  private static Instant instant(Timestamp timestamp) {
    return timestamp == null ? null : timestamp.toInstant();
  }

  public record DueWord(UUID wordId, Instant nextReviewAt, String reason) {}
}
