package life.awordlater.subscription.repository;

import java.util.Collection;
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

  Optional<SubscriptionTransactionEntity>
      findByProviderAndProviderTransactionIdAndEventTypeAndStatus(
          SubscriptionProvider provider,
          String providerTransactionId,
          SubscriptionEventType eventType,
          SubscriptionTransactionStatus status);

  Optional<SubscriptionTransactionEntity>
      findFirstByProviderAndProviderTransactionIdAndStatusAndEventTypeIn(
          SubscriptionProvider provider,
          String providerTransactionId,
          SubscriptionTransactionStatus status,
          Collection<SubscriptionEventType> eventTypes);

  Optional<SubscriptionTransactionEntity> findFirstByProviderAndProviderTransactionIdAndOwnerId(
      SubscriptionProvider provider, String providerTransactionId, UUID ownerId);

  Optional<SubscriptionTransactionEntity> findFirstByProviderAndProviderTransactionId(
      SubscriptionProvider provider, String providerTransactionId);

  @org.springframework.data.jpa.repository.Query(
      """
      select coalesce(sum(transaction.amount), 0)
      from SubscriptionTransactionEntity transaction
      where transaction.originalTransactionId = :originalTransactionId
        and transaction.status = life.awordlater.subscription.model.SubscriptionTransactionStatus.APPLIED
        and transaction.eventType in (
            life.awordlater.subscription.model.SubscriptionEventType.REFUND_FULL,
            life.awordlater.subscription.model.SubscriptionEventType.REFUND_PARTIAL
        )
      """)
  java.math.BigDecimal sumAppliedRefunds(
      @org.springframework.data.repository.query.Param("originalTransactionId")
          UUID originalTransactionId);

  Optional<SubscriptionTransactionEntity>
      findFirstBySubscriptionIdAndStatusAndEventTypeInOrderByOccurredAtDescRecordedAtDescIdDesc(
          UUID subscriptionId,
          SubscriptionTransactionStatus status,
          Collection<SubscriptionEventType> eventTypes);

  java.util.List<SubscriptionTransactionEntity> findBySubscriptionIdAndStatusAndEventTypeIn(
      UUID subscriptionId,
      SubscriptionTransactionStatus status,
      Collection<SubscriptionEventType> eventTypes);

  Optional<SubscriptionTransactionEntity> findFirstByProviderAndProviderTransactionIdAndStatus(
      SubscriptionProvider provider,
      String providerTransactionId,
      SubscriptionTransactionStatus status);

  Page<SubscriptionTransactionEntity> findBySubscriptionIdOrderByRecordedAtAscIdAsc(
      UUID subscriptionId, Pageable pageable);

  Page<SubscriptionTransactionEntity> findByOwnerIdOrderByRecordedAtDescIdDesc(
      UUID ownerId, Pageable pageable);
}
