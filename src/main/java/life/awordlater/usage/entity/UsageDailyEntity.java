package life.awordlater.usage.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.UUID;
import life.awordlater.shared.persistence.AuditableEntity;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "usage_daily")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UsageDailyEntity extends AuditableEntity {

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "usage_date", nullable = false)
  private LocalDate usageDate;

  @Column(name = "addition_count", nullable = false)
  private int additionCount;

  @Column(name = "reminder_count", nullable = false)
  private int reminderCount;
}
