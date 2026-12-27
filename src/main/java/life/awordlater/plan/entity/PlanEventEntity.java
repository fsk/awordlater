package life.awordlater.plan.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.shared.persistence.BaseEntity;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "plan_events")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PlanEventEntity extends BaseEntity {

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(
      name = "plan_id",
      nullable = false,
      foreignKey = @ForeignKey(name = "fk_plan_events_plan"))
  private PlanEntity plan;

  @Column(name = "word_id", nullable = false)
  private UUID wordId;

  @Column(name = "scheduled_at", nullable = false)
  private Instant scheduledAt;

  @Column(nullable = false)
  private int position;

  static PlanEventEntity create(PlanEntity plan, UUID wordId, Instant scheduledAt, int position) {
    PlanEventEntity event = new PlanEventEntity();
    event.plan = plan;
    event.wordId = wordId;
    event.scheduledAt = scheduledAt;
    event.position = position;
    return event;
  }
}
