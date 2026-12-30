package life.awordlater.subscription.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SubscriptionRepository extends JpaRepository<SubscriptionEntity, UUID> {

  Optional<SubscriptionEntity> findByIdAndOwnerId(UUID id, UUID ownerId);

  Optional<SubscriptionEntity> findByProviderAndProviderSubscriptionId(
      SubscriptionProvider provider, String providerSubscriptionId);

  @Query(
      """
      select subscription
      from SubscriptionEntity subscription
      where subscription.ownerId = :ownerId
        and subscription.status in (
            life.awordlater.subscription.model.SubscriptionStatus.ACTIVE,
            life.awordlater.subscription.model.SubscriptionStatus.GRACE_PERIOD
        )
      """)
  Optional<SubscriptionEntity> findOccupyingByOwnerId(@Param("ownerId") UUID ownerId);

  List<SubscriptionEntity> findByOwnerIdAndStatusIn(
      UUID ownerId, Collection<SubscriptionStatus> statuses);

  List<SubscriptionEntity> findByOwnerIdOrderByStartedAtDescIdDesc(UUID ownerId);
}
