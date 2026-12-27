package life.awordlater.plan.repository;

import java.util.Optional;
import java.util.UUID;
import life.awordlater.plan.entity.PlanEntity;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlanRepository extends JpaRepository<PlanEntity, UUID> {

  @EntityGraph(attributePaths = "events")
  Optional<PlanEntity> findByOwnerIdAndClientPlanId(UUID ownerId, UUID clientPlanId);
}
