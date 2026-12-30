package life.awordlater.subscription.service;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.entity.SubscriptionPurchaseRequestEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.EventProcessingResult;
import life.awordlater.subscription.model.MockBillingCalendar;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.PurchaseRequestStatus;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import life.awordlater.subscription.provider.PaymentProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.repository.SubscriptionTransactionRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SubscriptionService {

  private final AccountLockService accountLocks;
  private final SubscriptionRepository subscriptions;
  private final SubscriptionTransactionRepository transactions;
  private final SubscriptionPurchaseRequestService purchaseRequests;
  private final SubscriptionEventProcessor events;
  private final SubscriptionHistoryWriter history;
  private final ObjectProvider<PaymentProvider> paymentProviders;
  private final MockPaymentAccess mockPaymentAccess;
  private final Clock clock;

  public SubscriptionService(
      AccountLockService accountLocks,
      SubscriptionRepository subscriptions,
      SubscriptionTransactionRepository transactions,
      SubscriptionPurchaseRequestService purchaseRequests,
      SubscriptionEventProcessor events,
      SubscriptionHistoryWriter history,
      ObjectProvider<PaymentProvider> paymentProviders,
      MockPaymentAccess mockPaymentAccess,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.subscriptions = subscriptions;
    this.transactions = transactions;
    this.purchaseRequests = purchaseRequests;
    this.events = events;
    this.history = history;
    this.paymentProviders = paymentProviders;
    this.mockPaymentAccess = mockPaymentAccess;
    this.clock = clock;
  }

  public EventProcessingResult purchase(UUID ownerId, String requestId, SubscriptionPlan plan) {
    PaymentProvider provider = requireProvider();
    PurchaseRequest request = new PurchaseRequest(ownerId, requestId, plan);
    SubscriptionPurchaseRequestEntity stored = purchaseRequests.accept(request);
    if (stored.getStatus() == PurchaseRequestStatus.COMPLETED) {
      return new EventProcessingResult(
          EventProcessingOutcome.REPLAYED, stored.getSubscriptionId(), stored.getProviderEventId());
    }
    VerifiedPaymentEvent event =
        stored.getStatus() == PurchaseRequestStatus.CHARGED
            ? stored.chargedEvent()
            : provider.purchase(request);
    purchaseRequests.markCharged(ownerId, requestId, event);
    EventProcessingResult result = events.apply(ownerId, event);
    purchaseRequests.complete(ownerId, requestId, result.subscriptionId());
    return result;
  }

  public EventProcessingResult failPurchase(UUID ownerId, String requestId, SubscriptionPlan plan) {
    PaymentProvider provider = requireProvider();
    PurchaseRequest request = new PurchaseRequest(ownerId, requestId, plan);
    purchaseRequests.accept(request);
    VerifiedPaymentEvent event = provider.failPurchase(request);
    EventProcessingResult result = events.apply(ownerId, event);
    purchaseRequests.fail(ownerId, requestId);
    return result;
  }

  public EventProcessingResult apply(UUID ownerId, VerifiedPaymentEvent event) {
    return events.apply(ownerId, event);
  }

  public EventProcessingResult renew(UUID ownerId) {
    SubscriptionEntity occupying = occupyingOutsideTransaction(ownerId);
    Instant periodStart = occupying.getExpiresAt();
    SubscriptionPlan nextPlan =
        occupying.getPendingPlan() == null ? occupying.getPlan() : occupying.getPendingPlan();
    Instant periodEnd =
        occupying.getPendingPlan() == null
            ? MockBillingCalendar.nextPeriodEnd(
                nextPlan, occupying.getBillingAnchorAt(), occupying.getExpiresAt())
            : MockBillingCalendar.firstPeriodEnd(nextPlan, periodStart);
    return events.apply(
        ownerId,
        requireProvider()
            .renew(occupying.getProviderSubscriptionId(), nextPlan, periodStart, periodEnd));
  }

  public EventProcessingResult failRenewal(UUID ownerId) {
    SubscriptionEntity occupying = occupyingOutsideTransaction(ownerId);
    return events.apply(
        ownerId,
        requireProvider()
            .failRenewal(
                occupying.getProviderSubscriptionId(),
                occupying.getPlan(),
                occupying.getStartedAt(),
                occupying.getExpiresAt()));
  }

  public EventProcessingResult refundFull(UUID ownerId, String originalTransactionId) {
    return events.apply(
        ownerId,
        requireProvider()
            .refundFull(
                providerSubscriptionIdForOriginal(ownerId, originalTransactionId),
                originalTransactionId));
  }

  public EventProcessingResult refundPartial(
      UUID ownerId, String originalTransactionId, String amount) {
    return events.apply(
        ownerId,
        requireProvider()
            .refundPartial(
                providerSubscriptionIdForOriginal(ownerId, originalTransactionId),
                originalTransactionId,
                amount));
  }

  public EventProcessingResult revoke(UUID ownerId) {
    SubscriptionEntity target = occupyingOrLatest(ownerId);
    return events.apply(ownerId, requireProvider().revoke(target.getProviderSubscriptionId()));
  }

  @Transactional
  public EventProcessingResult cancelAutoRenewal(UUID ownerId) {
    accountLocks.lockRequired(ownerId);
    Instant now = clock.instant();
    SubscriptionEntity occupying = requireOccupying(ownerId);
    if (occupying.isLifetime()) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    if (occupying.isExpiredAt(now)) {
      occupying.expire(now);
      subscriptions.saveAndFlush(occupying);
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    if (!occupying.isAutoRenewEnabled()) {
      return new EventProcessingResult(EventProcessingOutcome.REPLAYED, occupying.getId(), null);
    }
    occupying.disableAutoRenewal(now);
    occupying.clearPendingPlanChange();
    subscriptions.saveAndFlush(occupying);
    history.internal(
        ownerId,
        occupying.getId(),
        occupying.getProvider(),
        SubscriptionEventType.AUTO_RENEW_DISABLED,
        occupying.getPlan(),
        now,
        now);
    return new EventProcessingResult(EventProcessingOutcome.APPLIED, occupying.getId(), null);
  }

  @Transactional
  public EventProcessingResult restoreAutoRenewal(UUID ownerId) {
    accountLocks.lockRequired(ownerId);
    Instant now = clock.instant();
    SubscriptionEntity occupying = requireOccupying(ownerId);
    if (occupying.isLifetime() || occupying.isExpiredAt(now) || !occupying.grantsPremiumAt(now)) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    if (occupying.isAutoRenewEnabled()) {
      return new EventProcessingResult(EventProcessingOutcome.REPLAYED, occupying.getId(), null);
    }
    occupying.restoreAutoRenewal();
    subscriptions.saveAndFlush(occupying);
    history.internal(
        ownerId,
        occupying.getId(),
        occupying.getProvider(),
        SubscriptionEventType.AUTO_RENEW_ENABLED,
        occupying.getPlan(),
        now,
        now);
    return new EventProcessingResult(EventProcessingOutcome.APPLIED, occupying.getId(), null);
  }

  @Transactional
  public EventProcessingResult schedulePlanChange(UUID ownerId, SubscriptionPlan pendingPlan) {
    accountLocks.lockRequired(ownerId);
    Instant now = clock.instant();
    SubscriptionEntity occupying = requireOccupying(ownerId);
    if (occupying.isLifetime() || pendingPlan == SubscriptionPlan.LIFETIME) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    if (occupying.getPlan() == pendingPlan) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    if (pendingPlan.equals(occupying.getPendingPlan())) {
      return new EventProcessingResult(EventProcessingOutcome.REPLAYED, occupying.getId(), null);
    }
    occupying.schedulePlanChange(pendingPlan, occupying.getExpiresAt());
    subscriptions.saveAndFlush(occupying);
    history.internal(
        ownerId,
        occupying.getId(),
        occupying.getProvider(),
        SubscriptionEventType.PLAN_CHANGE_SCHEDULED,
        pendingPlan,
        now,
        now);
    return new EventProcessingResult(EventProcessingOutcome.APPLIED, occupying.getId(), null);
  }

  private SubscriptionEntity occupyingOutsideTransaction(UUID ownerId) {
    return subscriptions
        .findOccupyingByOwnerId(ownerId)
        .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
  }

  private SubscriptionEntity occupyingOrLatest(UUID ownerId) {
    return subscriptions
        .findOccupyingByOwnerId(ownerId)
        .or(
            () ->
                subscriptions.findByOwnerIdOrderByStartedAtDescIdDesc(ownerId).stream().findFirst())
        .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
  }

  private String providerSubscriptionIdForOriginal(UUID ownerId, String originalTransactionId) {
    SubscriptionProvider provider = requireProvider().provider();
    return transactions
        .findFirstByProviderAndProviderTransactionId(provider, originalTransactionId)
        .filter(transaction -> ownerId.equals(transaction.getOwnerId()))
        .map(transaction -> transaction.getSubscriptionId())
        .flatMap(subscriptionId -> subscriptions.findByIdAndOwnerId(subscriptionId, ownerId))
        .map(SubscriptionEntity::getProviderSubscriptionId)
        .orElseGet(
            () ->
                subscriptions
                    .findOccupyingByOwnerId(ownerId)
                    .map(SubscriptionEntity::getProviderSubscriptionId)
                    .orElse(null));
  }

  private SubscriptionEntity requireOccupying(UUID ownerId) {
    return subscriptions
        .findOccupyingByOwnerId(ownerId)
        .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
  }

  private PaymentProvider requireProvider() {
    if (!mockPaymentAccess.mockSubscriptionsMayGrant()) {
      throw new BusinessException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
    }
    PaymentProvider provider = paymentProviders.getIfAvailable();
    if (provider == null) {
      throw new BusinessException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
    }
    return provider;
  }
}
