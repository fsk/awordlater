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

  public void insertEligibleCycleWords(
      UUID ownerId,
      UUID cycleId,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[3 + eligibility.length];
    args[0] = cycleId;
    args[1] = ownerId;
    System.arraycopy(eligibility, 0, args, 2, eligibility.length);
    args[args.length - 1] = cycleId;
    jdbc.update(
        """
        insert into learning_random_cycle_words(
            cycle_id, owner_id, word_id, selection_key, selected_at)
        select ?, ?, w.id, (floor(random() * 9223372036854775807))::bigint, null
        from words w
        where
        """
            + ELIGIBLE
            + """
              and not exists (
                select 1 from learning_random_cycle_words existing
                where existing.cycle_id = ? and existing.word_id = w.id
              )
            on conflict (cycle_id, word_id) do nothing
            """,
        args);
  }

  public Optional<UUID> pickRandom(
      UUID cycleId,
      UUID ownerId,
      UUID previousWordId,
      boolean avoidPrevious,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[3 + eligibility.length];
    args[0] = cycleId;
    args[1] = avoidPrevious;
    args[2] = previousWordId;
    System.arraycopy(eligibility, 0, args, 3, eligibility.length);
    List<UUID> picked =
        jdbc.query(
            """
            select c.word_id
            from learning_random_cycle_words c
            where c.cycle_id = ?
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
          cycleId, ownerId, previousWordId, false, premium, selectionRequired, source, target);
    }
    return picked.stream().findFirst();
  }

  public int unselectedEligible(
      UUID cycleId,
      UUID ownerId,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[1 + eligibility.length];
    args[0] = cycleId;
    System.arraycopy(eligibility, 0, args, 1, eligibility.length);
    Integer count =
        jdbc.queryForObject(
            """
            select count(*)
            from learning_random_cycle_words c
            where c.cycle_id = ?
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

  public Optional<DueWord> pickSpaced(
      UUID ownerId,
      Instant now,
      boolean premium,
      boolean selectionRequired,
      String source,
      String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] failedArgs = new Object[2 + eligibility.length];
    failedArgs[0] = ownerId;
    failedArgs[1] = Timestamp.from(now);
    System.arraycopy(eligibility, 0, failedArgs, 2, eligibility.length);
    List<DueWord> failed =
        jdbc.query(
            """
            select p.word_id, p.next_review_at
            from learning_progress p
            join words w on w.id = p.word_id
            where p.owner_id = ?
              and p.last_outcome = 'NOT_REMEMBERED'
              and p.next_review_at <= ?
              and
            """
                + ELIGIBLE
                + """
            order by p.next_review_at, p.word_id
            limit 1
            """,
            (rs, row) ->
                new DueWord(
                    rs.getObject("word_id", UUID.class),
                    rs.getTimestamp("next_review_at").toInstant(),
                    "FAILED_RETRY"),
            failedArgs);
    if (!failed.isEmpty()) {
      return Optional.of(failed.getFirst());
    }
    List<DueWord> fresh =
        jdbc.query(
            """
            select w.id as word_id, w.created_at as next_review_at
            from words w
            left join learning_progress p on p.word_id = w.id
            where p.word_id is null
              and
            """
                + ELIGIBLE
                + """
            order by w.created_at, w.id
            limit 1
            """,
            (rs, row) ->
                new DueWord(
                    rs.getObject("word_id", UUID.class),
                    rs.getTimestamp("next_review_at").toInstant(),
                    "NEW"),
            eligibility);
    if (!fresh.isEmpty()) {
      return Optional.of(fresh.getFirst());
    }
    List<DueWord> due =
        jdbc.query(
            """
            select p.word_id, p.next_review_at
            from learning_progress p
            join words w on w.id = p.word_id
            where p.owner_id = ?
              and p.next_review_at <= ?
              and
            """
                + ELIGIBLE
                + """
            order by p.next_review_at, p.word_id
            limit 1
            """,
            (rs, row) ->
                new DueWord(
                    rs.getObject("word_id", UUID.class),
                    rs.getTimestamp("next_review_at").toInstant(),
                    "REVIEW"),
            failedArgs);
    return due.stream().findFirst();
  }

  public Optional<Instant> earliestNextReview(
      UUID ownerId, boolean premium, boolean selectionRequired, String source, String target) {
    Object[] eligibility = eligibilityArgs(ownerId, premium, selectionRequired, source, target);
    Object[] args = new Object[1 + eligibility.length];
    args[0] = ownerId;
    System.arraycopy(eligibility, 0, args, 1, eligibility.length);
    List<Instant> values =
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
    return values.stream().filter(value -> value != null).findFirst();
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
    return (due == null ? 0 : due) + (fresh == null ? 0 : fresh);
  }

  static Object[] eligibilityArgs(
      UUID ownerId, boolean premium, boolean selectionRequired, String source, String target) {
    return new Object[] {ownerId, premium, selectionRequired, source, source, target, source};
  }

  public record DueWord(UUID wordId, Instant nextReviewAt, String reason) {}
}
