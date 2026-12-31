package life.awordlater.usage.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.usage.dto.response.UsageCountsResponse;
import life.awordlater.usage.entity.UsageDailyEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UsageDailyRepository extends JpaRepository<UsageDailyEntity, UUID> {

  Optional<UsageDailyEntity> findByOwnerIdAndUsageDate(UUID ownerId, LocalDate usageDate);

  // Constructor projection so currentUsage() reads current database counters
  // instead of a previously loaded managed UsageDailyEntity.
  @Query(
      """
      select new life.awordlater.usage.dto.response.UsageCountsResponse(
          usage.additionCount, usage.reminderCount)
      from UsageDailyEntity usage
      where usage.ownerId = :ownerId and usage.usageDate = :usageDate
      """)
  Optional<UsageCountsResponse> findCountsByOwnerIdAndUsageDate(
      @Param("ownerId") UUID ownerId, @Param("usageDate") LocalDate usageDate);

  // Native upsert bypasses the persistence context. Callers must re-read usage rows
  // after a successful charge. clearAutomatically stays false so unrelated managed
  // entities, including a locked AccountEntity, remain managed.
  @Modifying(clearAutomatically = false, flushAutomatically = true)
  @Query(
      value =
          """
            insert into usage_daily(
                id, owner_id, usage_date, addition_count, reminder_count, created_at, updated_at
            )
            select
                gen_random_uuid(), :ownerId, :usageDate, :additionCount, :reminderCount, :now, :now
            where :additionCount >= 0
              and :reminderCount >= 0
              and (:additionCount > 0 or :reminderCount > 0)
              and (
                :additionCount = 0
                or :unlimitedAdditions
                or :additionCount <= :additionLimit
              )
              and (
                :reminderCount = 0
                or :unlimitedReminders
                or :reminderCount <= :reminderLimit
              )
            on conflict (owner_id, usage_date) do update set
                addition_count = usage_daily.addition_count + excluded.addition_count,
                reminder_count = usage_daily.reminder_count + excluded.reminder_count,
                updated_at = excluded.updated_at
            where excluded.addition_count >= 0
              and excluded.reminder_count >= 0
              and (
                excluded.addition_count = 0
                or :unlimitedAdditions
                or usage_daily.addition_count + excluded.addition_count <= :additionLimit
              )
              and (
                excluded.reminder_count = 0
                or :unlimitedReminders
                or usage_daily.reminder_count + excluded.reminder_count <= :reminderLimit
              )
            """,
      nativeQuery = true)
  int charge(
      @Param("ownerId") UUID ownerId,
      @Param("usageDate") LocalDate usageDate,
      @Param("additionCount") int additionCount,
      @Param("reminderCount") int reminderCount,
      @Param("unlimitedAdditions") boolean unlimitedAdditions,
      @Param("additionLimit") int additionLimit,
      @Param("unlimitedReminders") boolean unlimitedReminders,
      @Param("reminderLimit") int reminderLimit,
      @Param("now") Instant now);
}
