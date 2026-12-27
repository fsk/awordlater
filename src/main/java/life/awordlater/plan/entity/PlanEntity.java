package life.awordlater.plan.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import life.awordlater.shared.persistence.AuditableEntity;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "plans")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PlanEntity extends AuditableEntity {

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "client_plan_id", nullable = false)
  private UUID clientPlanId;

  @Column(name = "start_at", nullable = false)
  private Instant startAt;

  @Column(nullable = false)
  private int minutes;

  @Column(name = "reminder_count", nullable = false)
  private int reminderCount;

  @OneToMany(
      mappedBy = "plan",
      cascade = CascadeType.ALL,
      orphanRemoval = true,
      fetch = FetchType.LAZY)
  @OrderBy("position ASC")
  private List<PlanEventEntity> events = new ArrayList<>();

  @Builder
  private PlanEntity(
      UUID ownerId, UUID clientPlanId, Instant startAt, int minutes, int reminderCount) {
    this.ownerId = ownerId;
    this.clientPlanId = clientPlanId;
    this.startAt = startAt;
    this.minutes = minutes;
    this.reminderCount = reminderCount;
  }

  public void addEvent(UUID wordId, Instant scheduledAt, int position) {
    PlanEventEntity event = PlanEventEntity.create(this, wordId, scheduledAt, position);
    events.add(event);
  }

  public boolean matchesRequest(Instant startAt, int minutes, int reminderCount) {
    return this.startAt.equals(startAt)
        && this.minutes == minutes
        && this.reminderCount == reminderCount;
  }

  public List<PlanEventEntity> getEvents() {
    return List.copyOf(events);
  }
}
