package life.awordlater.usage.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.usage.entity.UsageDailyEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UsageDailyRepository extends JpaRepository<UsageDailyEntity, UUID> {

  Optional<UsageDailyEntity> findByOwnerIdAndUsageDate(UUID ownerId, LocalDate usageDate);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      value =
          """
            insert into usage_daily(
                id, owner_id, usage_date, addition_count, reminder_count, created_at, updated_at
            ) values (
                gen_random_uuid(), :ownerId, :usageDate, :additionCount, :reminderCount, :now, :now
            )
            on conflict (owner_id, usage_date) do update set
                addition_count = usage_daily.addition_count + excluded.addition_count,
                reminder_count = usage_daily.reminder_count + excluded.reminder_count,
                updated_at = excluded.updated_at
            where :premium or (
                usage_daily.addition_count + excluded.addition_count <= :dailyLimit
                and usage_daily.reminder_count + excluded.reminder_count <= :dailyLimit
            )
            """,
      nativeQuery = true)
  int charge(
      @Param("ownerId") UUID ownerId,
      @Param("usageDate") LocalDate usageDate,
      @Param("additionCount") int additionCount,
      @Param("reminderCount") int reminderCount,
      @Param("premium") boolean premium,
      @Param("dailyLimit") int dailyLimit,
      @Param("now") Instant now);
}
