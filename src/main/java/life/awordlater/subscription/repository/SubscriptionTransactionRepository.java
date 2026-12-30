package life.awordlater.subscription.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.subscription.entity.SubscriptionTransactionEntity;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionTransactionStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

public interface SubscriptionTransactionRepository
    extends Repository<SubscriptionTransactionEntity, UUID> {

  SubscriptionTransactionEntity save(SubscriptionTransactionEntity transaction);

  Optional<SubscriptionTransactionEntity> findById(UUID id);

  Optional<SubscriptionTransactionEntity> findByProviderAndProviderEventId(
      SubscriptionProvider provider, String providerEventId);

  Optional<SubscriptionTransactionEntity> findByProviderAndProviderTransactionIdAndEventType(
      SubscriptionProvider provider, String providerTransactionId, SubscriptionEventType eventType);

  Optional<SubscriptionTransactionEntity> findFirstByProviderAndProviderTransactionId(
      SubscriptionProvider provider, String providerTransactionId);

  List<SubscriptionTransactionEntity> findByOriginalTransactionId(UUID originalTransactionId);

  Optional<SubscriptionTransactionEntity>
      findFirstBySubscriptionIdAndStatusAndEventTypeInOrderByOccurredAtDescRecordedAtDesc(
          UUID subscriptionId,
          SubscriptionTransactionStatus status,
          Collection<SubscriptionEventType> eventTypes);

  Page<SubscriptionTransactionEntity> findBySubscriptionIdOrderByRecordedAtAscIdAsc(
      UUID subscriptionId, Pageable pageable);

  Page<SubscriptionTransactionEntity> findByOwnerIdOrderByRecordedAtDescIdDesc(
      UUID ownerId, Pageable pageable);
}
