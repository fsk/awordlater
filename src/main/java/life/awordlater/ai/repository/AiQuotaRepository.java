package life.awordlater.ai.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AiQuotaRepository {

  private final JdbcTemplate jdbc;

  public AiQuotaRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void expireStale(UUID ownerId, Instant now) {
    jdbc.update(
        """
        update ai_quota_reservations
        set status = 'EXPIRED', finalized_at = ?
        where owner_id = ? and status = 'RESERVED' and expires_at <= ?
        """,
        Timestamp.from(now),
        ownerId,
        Timestamp.from(now));
  }

  public int successfulCount(UUID ownerId, LocalDate day) {
    List<Integer> counts =
        jdbc.query(
            """
            select successful_count from ai_usage_daily
            where owner_id = ? and usage_date = ?
            """,
            (rs, row) -> rs.getInt("successful_count"),
            ownerId,
            day);
    return counts.isEmpty() ? 0 : counts.getFirst();
  }

  public int failedAttempts(UUID ownerId, LocalDate day) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from ai_quota_reservations
            where owner_id = ? and usage_date = ? and status in ('RELEASED', 'EXPIRED')
            """,
            Integer.class,
            ownerId,
            day);
    return count == null ? 0 : count;
  }

  public int activeReservations(UUID ownerId, LocalDate day, Instant now) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from ai_quota_reservations
            where owner_id = ? and usage_date = ? and status = 'RESERVED' and expires_at > ?
            """,
            Integer.class,
            ownerId,
            day,
            Timestamp.from(now));
    return count == null ? 0 : count;
  }

  public UUID reserve(UUID ownerId, LocalDate day, UUID attemptId, Instant now, Instant expiresAt) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        insert into ai_usage_daily(owner_id, usage_date, successful_count, created_at, updated_at)
        values (?, ?, 0, ?, ?)
        on conflict (owner_id, usage_date) do nothing
        """,
        ownerId,
        day,
        Timestamp.from(now),
        Timestamp.from(now));
    jdbc.update(
        """
        insert into ai_quota_reservations(
            id, owner_id, usage_date, attempt_id, status, reserved_at, expires_at)
        values (?, ?, ?, ?, 'RESERVED', ?, ?)
        """,
        id,
        ownerId,
        day,
        attemptId,
        Timestamp.from(now),
        Timestamp.from(expiresAt));
    return id;
  }

  public boolean consume(UUID reservationId, UUID ownerId, UUID attemptId, Instant now) {
    int updated =
        jdbc.update(
            """
            update ai_quota_reservations
            set status = 'CONSUMED', finalized_at = ?
            where id = ? and owner_id = ? and attempt_id = ? and status = 'RESERVED'
              and expires_at > ?
            """,
            Timestamp.from(now),
            reservationId,
            ownerId,
            attemptId,
            Timestamp.from(now));
    if (updated != 1) {
      return false;
    }
    jdbc.update(
        """
        update ai_usage_daily
        set successful_count = successful_count + 1, updated_at = ?
        where owner_id = (
            select owner_id from ai_quota_reservations where id = ?
        ) and usage_date = (
            select usage_date from ai_quota_reservations where id = ?
        )
        """,
        Timestamp.from(now),
        reservationId,
        reservationId);
    return true;
  }

  public boolean extend(
      UUID reservationId, UUID ownerId, UUID attemptId, Instant now, Instant expiresAt) {
    return jdbc.update(
            """
            update ai_quota_reservations
            set expires_at = ?
            where id = ? and owner_id = ? and attempt_id = ? and status = 'RESERVED'
              and expires_at > ?
            """,
            Timestamp.from(expiresAt),
            reservationId,
            ownerId,
            attemptId,
            Timestamp.from(now))
        == 1;
  }

  public void release(UUID reservationId, UUID ownerId, UUID attemptId, Instant now) {
    jdbc.update(
        """
        update ai_quota_reservations
        set status = 'RELEASED', finalized_at = ?
        where id = ? and owner_id = ? and attempt_id = ? and status = 'RESERVED'
        """,
        Timestamp.from(now),
        reservationId,
        ownerId,
        attemptId);
  }

  public Optional<ReservationRow> findByAttempt(UUID attemptId) {
    return jdbc
        .query(
            """
            select id, owner_id, usage_date, attempt_id, status
            from ai_quota_reservations where attempt_id = ?
            """,
            (rs, row) ->
                new ReservationRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject("owner_id", UUID.class),
                    rs.getDate("usage_date").toLocalDate(),
                    rs.getObject("attempt_id", UUID.class),
                    rs.getString("status")),
            attemptId)
        .stream()
        .findFirst();
  }

  public record ReservationRow(
      UUID id, UUID ownerId, LocalDate usageDate, UUID attemptId, String status) {}
}
