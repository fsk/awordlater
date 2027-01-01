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

  @org.springframework.data.jpa.repository.Query(
      """
      select new life.awordlater.subscription.repository.PaymentCoverageProjection(
          payment.id,
          payment.coverageStartAt,
          payment.coverageEndAt,
          payment.purchasedPlan,
          payment.amount)
      from SubscriptionTransactionEntity payment
      where payment.subscriptionId = :subscriptionId
        and payment.status = life.awordlater.subscription.model.SubscriptionTransactionStatus.APPLIED
        and payment.eventType in :eventTypes
      """)
  java.util.List<PaymentCoverageProjection> findAppliedPaymentCoverages(
      @org.springframework.data.repository.query.Param("subscriptionId") UUID subscriptionId,
      @org.springframework.data.repository.query.Param("eventTypes")
          Collection<SubscriptionEventType> eventTypes);

  @org.springframework.data.jpa.repository.Query(
      """
      select new life.awordlater.subscription.repository.PaymentCoverageProjection(
          payment.id,
          payment.coverageStartAt,
          payment.coverageEndAt,
          payment.purchasedPlan,
          payment.amount)
      from SubscriptionTransactionEntity payment
      where payment.subscriptionId = :subscriptionId
        and payment.status = life.awordlater.subscription.model.SubscriptionTransactionStatus.APPLIED
        and payment.eventType in :eventTypes
        and payment.coverageStartAt = :coverageStart
        and payment.coverageEndAt = :coverageEnd
      """)
  java.util.List<PaymentCoverageProjection> findAppliedPaymentCoveragesForPeriod(
      @org.springframework.data.repository.query.Param("subscriptionId") UUID subscriptionId,
      @org.springframework.data.repository.query.Param("eventTypes")
          Collection<SubscriptionEventType> eventTypes,
      @org.springframework.data.repository.query.Param("coverageStart")
          java.time.Instant coverageStart,
      @org.springframework.data.repository.query.Param("coverageEnd")
          java.time.Instant coverageEnd);

  @org.springframework.data.jpa.repository.Query(
      """
      select new life.awordlater.subscription.repository.RefundTotalProjection(
          refund.originalTransactionId,
          coalesce(sum(refund.amount), 0))
      from SubscriptionTransactionEntity refund
      where refund.originalTransactionId in :originalTransactionIds
        and refund.status = life.awordlater.subscription.model.SubscriptionTransactionStatus.APPLIED
        and refund.eventType in (
            life.awordlater.subscription.model.SubscriptionEventType.REFUND_FULL,
            life.awordlater.subscription.model.SubscriptionEventType.REFUND_PARTIAL)
      group by refund.originalTransactionId
      """)
  java.util.List<RefundTotalProjection> sumAppliedRefundsByOriginalIds(
      @org.springframework.data.repository.query.Param("originalTransactionIds")
          Collection<UUID> originalTransactionIds);

  @org.springframework.data.jpa.repository.Query(
      value =
          """
          select payment.purchased_plan as "plan",
                 payment.coverage_start_at as "coverageStartAt",
                 payment.coverage_end_at as "coverageEndAt"
          from subscription_transactions payment
          where payment.subscription_id = :subscriptionId
            and payment.status = 'APPLIED'
            and payment.event_type in (
                'PURCHASE_SUCCEEDED', 'RENEWAL_SUCCEEDED', 'LIFETIME_ACTIVATED')
            and payment.coverage_start_at is not null
            and payment.coverage_start_at <= :at
            and (payment.coverage_end_at is null or payment.coverage_end_at > :at)
            and (
                payment.amount is null
                or coalesce((
                    select sum(refund.amount)
                    from subscription_transactions refund
                    where refund.original_transaction_id = payment.id
                      and refund.status = 'APPLIED'
                      and refund.event_type in ('REFUND_FULL', 'REFUND_PARTIAL')
                ), 0) < payment.amount
            )
          order by payment.coverage_start_at, payment.id
          limit 1
          """,
      nativeQuery = true)
  java.util.Optional<CoveringPeriodProjection> findCoveringPeriodAt(
      @org.springframework.data.repository.query.Param("subscriptionId") UUID subscriptionId,
      @org.springframework.data.repository.query.Param("at") java.time.Instant at);

  @org.springframework.data.jpa.repository.Query(
      value =
          """
          select exists (
            select 1
            from subscription_transactions payment
            where payment.owner_id = :ownerId
              and payment.status = 'APPLIED'
              and payment.event_type in (
                  'PURCHASE_SUCCEEDED', 'RENEWAL_SUCCEEDED', 'LIFETIME_ACTIVATED')
              and payment.coverage_start_at is not null
              and payment.coverage_start_at > :after
              and payment.coverage_start_at <= :now
              and (:allowMock = true or payment.provider <> 'MOCK')
              and (
                  payment.amount is null
                  or coalesce((
                      select sum(refund.amount)
                      from subscription_transactions refund
                      where refund.original_transaction_id = payment.id
                        and refund.status = 'APPLIED'
                        and refund.event_type in ('REFUND_FULL', 'REFUND_PARTIAL')
                  ), 0) < payment.amount
              )
          )
          """,
      nativeQuery = true)
  boolean existsEffectivePremiumStartedAfter(
      @org.springframework.data.repository.query.Param("ownerId") UUID ownerId,
      @org.springframework.data.repository.query.Param("after") java.time.Instant after,
      @org.springframework.data.repository.query.Param("now") java.time.Instant now,
      @org.springframework.data.repository.query.Param("allowMock") boolean allowMock);

  Optional<SubscriptionTransactionEntity> findFirstByProviderAndProviderTransactionIdAndStatus(
      SubscriptionProvider provider,
      String providerTransactionId,
      SubscriptionTransactionStatus status);

  Page<SubscriptionTransactionEntity> findBySubscriptionIdOrderByRecordedAtAscIdAsc(
      UUID subscriptionId, Pageable pageable);

  Page<SubscriptionTransactionEntity> findByOwnerIdOrderByRecordedAtDescIdDesc(
      UUID ownerId, Pageable pageable);
}
