package life.awordlater.subscription.repository;

import java.util.Optional;
import java.util.UUID;
import life.awordlater.subscription.entity.SubscriptionTransactionEntity;
import life.awordlater.subscription.model.SubscriptionProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

public interface SubscriptionTransactionRepository
    extends Repository<SubscriptionTransactionEntity, UUID> {

  SubscriptionTransactionEntity save(SubscriptionTransactionEntity transaction);

  Optional<SubscriptionTransactionEntity> findById(UUID id);

  Optional<SubscriptionTransactionEntity> findByProviderAndProviderEventId(
      SubscriptionProvider provider, String providerEventId);

  Page<SubscriptionTransactionEntity> findBySubscriptionIdOrderByRecordedAtAscIdAsc(
      UUID subscriptionId, Pageable pageable);

  Page<SubscriptionTransactionEntity> findByOwnerIdOrderByRecordedAtDescIdDesc(
      UUID ownerId, Pageable pageable);
}
