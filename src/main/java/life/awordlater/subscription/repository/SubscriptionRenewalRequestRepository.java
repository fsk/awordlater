package life.awordlater.subscription.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.subscription.entity.SubscriptionRenewalRequestEntity;
import life.awordlater.subscription.model.RenewalRequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionRenewalRequestRepository
    extends JpaRepository<SubscriptionRenewalRequestEntity, UUID> {

  Optional<SubscriptionRenewalRequestEntity> findByOwnerIdAndCommandId(
      UUID ownerId, String commandId);

  List<SubscriptionRenewalRequestEntity> findByOwnerIdAndStatusIn(
      UUID ownerId, Collection<RenewalRequestStatus> statuses);

  Optional<SubscriptionRenewalRequestEntity>
      findFirstByOwnerIdAndProviderSubscriptionIdAndExpectedPeriodStartAndExpectedPeriodEndAndStatusIn(
          UUID ownerId,
          String providerSubscriptionId,
          Instant expectedPeriodStart,
          Instant expectedPeriodEnd,
          Collection<RenewalRequestStatus> statuses);
}
