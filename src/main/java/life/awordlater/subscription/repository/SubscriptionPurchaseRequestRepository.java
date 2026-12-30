package life.awordlater.subscription.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.subscription.entity.SubscriptionPurchaseRequestEntity;
import life.awordlater.subscription.model.PurchaseRequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionPurchaseRequestRepository
    extends JpaRepository<SubscriptionPurchaseRequestEntity, UUID> {

  Optional<SubscriptionPurchaseRequestEntity> findByOwnerIdAndRequestId(
      UUID ownerId, String requestId);

  List<SubscriptionPurchaseRequestEntity> findByOwnerIdAndStatusIn(
      UUID ownerId, Collection<PurchaseRequestStatus> statuses);
}
