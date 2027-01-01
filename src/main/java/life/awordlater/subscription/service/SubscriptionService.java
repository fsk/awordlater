package life.awordlater.subscription.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.entity.SubscriptionPurchaseRequestEntity;
import life.awordlater.subscription.entity.SubscriptionRenewalRequestEntity;
import life.awordlater.subscription.entity.SubscriptionTransactionEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.EventProcessingResult;
import life.awordlater.subscription.model.PurchaseClaimResult;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.PurchaseRequestStatus;
import life.awordlater.subscription.model.RenewalCommand;
import life.awordlater.subscription.model.RenewalRequestStatus;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionTransactionStatus;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import life.awordlater.subscription.provider.PaymentProvider;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.repository.SubscriptionTransactionRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SubscriptionService {

  private static final Duration GRACE = Duration.ofHours(72);

  private final AccountLockService accountLocks;
  private final SubscriptionRepository subscriptions;
  private final SubscriptionTransactionRepository transactions;
  private final SubscriptionPurchaseRequestService purchaseRequests;
  private final SubscriptionEventProcessor events;
  private final SubscriptionHistoryWriter history;
  private final ObjectProvider<PaymentProvider> paymentProviders;
  private final MockPaymentAccess mockPaymentAccess;
  private final ProviderTransactionGuard providerGuard;
  private final PaidCoverageReader paidCoverage;
  private final SubscriptionRenewalRequestService renewalRequests;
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
      ProviderTransactionGuard providerGuard,
      PaidCoverageReader paidCoverage,
      SubscriptionRenewalRequestService renewalRequests,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.subscriptions = subscriptions;
    this.transactions = transactions;
    this.purchaseRequests = purchaseRequests;
    this.events = events;
    this.history = history;
    this.paymentProviders = paymentProviders;
    this.mockPaymentAccess = mockPaymentAccess;
    this.providerGuard = providerGuard;
    this.paidCoverage = paidCoverage;
    this.renewalRequests = renewalRequests;
    this.clock = clock;
  }

  public EventProcessingResult purchase(UUID ownerId, String requestId, SubscriptionPlan plan) {
    PaymentProvider provider = requireProvider();
    PurchaseRequest request = new PurchaseRequest(ownerId, requestId, plan);
    SubscriptionPurchaseRequestEntity stored = purchaseRequests.reserve(request);
    if (stored.getStatus() == PurchaseRequestStatus.COMPLETED) {
      return purchaseRequests.completedReplay(stored);
    }
    VerifiedPaymentEvent event;
    if (stored.getStatus() == PurchaseRequestStatus.CHARGED
        || stored.getStatus() == PurchaseRequestStatus.RECONCILIATION_REQUIRED) {
      event = stored.chargedEvent();
    } else {
      UUID attemptId = stored.getAttemptId();
      PurchaseClaimResult claim = purchaseRequests.claim(ownerId, requestId, attemptId);
      if (claim == PurchaseClaimResult.REJECTED) {
        stored = purchaseRequests.awaitCharge(ownerId, requestId);
        if (stored.getStatus() == PurchaseRequestStatus.COMPLETED) {
          return purchaseRequests.completedReplay(stored);
        }
        if (stored.getStatus() != PurchaseRequestStatus.CHARGED
            && stored.getStatus() != PurchaseRequestStatus.RECONCILIATION_REQUIRED) {
          throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
        }
        event = stored.chargedEvent();
      } else if (claim == PurchaseClaimResult.ALREADY_CLAIMED) {
        stored = awaitChargedRequest(ownerId, requestId);
        event = stored.chargedEvent();
      } else {
        providerGuard.requireNoActiveTransaction();
        event = provider.purchase(request, stored.getId(), reservedAt(stored));
        purchaseRequests.markCharged(ownerId, requestId, attemptId, event);
      }
    }
    try {
      EventProcessingResult result = events.apply(ownerId, event);
      if (result.outcome() == EventProcessingOutcome.APPLIED
          || result.outcome() == EventProcessingOutcome.REPLAYED) {
        purchaseRequests.complete(
            ownerId, requestId, stored.getAttemptId(), result.subscriptionId());
        return result;
      }
      purchaseRequests.requireReconciliation(ownerId, requestId);
      return new EventProcessingResult(
          EventProcessingOutcome.RECONCILIATION_REQUIRED,
          result.subscriptionId(),
          event.providerEventId());
    } catch (BusinessException exception) {
      purchaseRequests.requireReconciliation(ownerId, requestId);
      throw exception;
    }
  }

  public EventProcessingResult recoverPurchase(UUID ownerId, String requestId) {
    SubscriptionPurchaseRequestEntity stored = purchaseRequests.require(ownerId, requestId);
    if (stored.getStatus() == PurchaseRequestStatus.COMPLETED) {
      return purchaseRequests.completedReplay(stored);
    }
    if (stored.getStatus() == PurchaseRequestStatus.FAILED) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    return purchase(ownerId, requestId, stored.getPlan());
  }

  public EventProcessingResult failPurchase(UUID ownerId, String requestId, SubscriptionPlan plan) {
    PaymentProvider provider = requireProvider();
    PurchaseRequest request = new PurchaseRequest(ownerId, requestId, plan);
    SubscriptionPurchaseRequestEntity stored = purchaseRequests.reserve(request);
    if (stored.getStatus() == PurchaseRequestStatus.COMPLETED
        || stored.getStatus() == PurchaseRequestStatus.CHARGED
        || stored.getStatus() == PurchaseRequestStatus.RECONCILIATION_REQUIRED) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    UUID attemptId = stored.getAttemptId();
    PurchaseClaimResult claim = purchaseRequests.claim(ownerId, requestId, attemptId);
    if (claim != PurchaseClaimResult.ACQUIRED) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    providerGuard.requireNoActiveTransaction();
    VerifiedPaymentEvent event = provider.failPurchase(request, stored.getId(), reservedAt(stored));
    EventProcessingResult result = events.apply(ownerId, event);
    purchaseRequests.fail(ownerId, requestId, attemptId);
    return result;
  }

  public EventProcessingResult apply(UUID ownerId, VerifiedPaymentEvent event) {
    return events.apply(ownerId, event);
  }

  public RenewalCommand captureRenewal(UUID ownerId) {
    return renewalRequests.capture(ownerId);
  }

  public EventProcessingResult renew(UUID ownerId) {
    return renew(renewalRequests.capture(ownerId));
  }

  public EventProcessingResult renew(UUID ownerId, String commandId) {
    SubscriptionRenewalRequestEntity stored = renewalRequests.require(ownerId, commandId);
    return renew(
        new RenewalCommand(
            ownerId,
            stored.getCommandId(),
            stored.getExpectedPeriodStart(),
            stored.getExpectedPeriodEnd(),
            stored.getPlan()));
  }

  public EventProcessingResult renew(RenewalCommand command) {
    PaymentProvider provider = requireProvider();
    SubscriptionRenewalRequestEntity stored = renewalRequests.reserve(command);
    if (stored.getStatus() == RenewalRequestStatus.COMPLETED) {
      return renewalRequests.completedReplay(stored);
    }
    if (stored.getStatus() == RenewalRequestStatus.CANCELLED
        || stored.getStatus() == RenewalRequestStatus.FAILED) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    VerifiedPaymentEvent event;
    if (stored.getStatus() == RenewalRequestStatus.PROVIDER_OUTCOME_UNKNOWN) {
      if (!stored.hasChargedMetadata()) {
        throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
      }
      event = stored.chargedEvent();
    } else if (stored.getStatus() == RenewalRequestStatus.CHARGED
        || stored.getStatus() == RenewalRequestStatus.RECONCILIATION_REQUIRED) {
      event = stored.chargedEvent();
    } else {
      UUID attemptId = stored.getAttemptId();
      PurchaseClaimResult claim =
          renewalRequests.claim(command.ownerId(), command.commandId(), attemptId);
      if (claim == PurchaseClaimResult.REJECTED) {
        stored = renewalRequests.awaitCharge(command.ownerId(), command.commandId());
        if (stored.getStatus() == RenewalRequestStatus.COMPLETED) {
          return renewalRequests.completedReplay(stored);
        }
        if (stored.getStatus() != RenewalRequestStatus.CHARGED
            && stored.getStatus() != RenewalRequestStatus.RECONCILIATION_REQUIRED) {
          throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
        }
        event = stored.chargedEvent();
      } else if (claim == PurchaseClaimResult.ALREADY_CLAIMED) {
        stored = awaitChargedRenewal(command.ownerId(), command.commandId());
        if (stored.getStatus() == RenewalRequestStatus.COMPLETED) {
          return renewalRequests.completedReplay(stored);
        }
        if (stored.hasChargedMetadata()
            && (stored.getStatus() == RenewalRequestStatus.CHARGED
                || stored.getStatus() == RenewalRequestStatus.RECONCILIATION_REQUIRED)) {
          event = stored.chargedEvent();
        } else if (stored.getStatus() == RenewalRequestStatus.ACCEPTED
            && stored.getClaimedAt() != null) {
          if (!provider.supportsIdempotentRenewalReplay()) {
            renewalRequests.markProviderOutcomeUnknown(
                command.ownerId(), command.commandId(), stored.getAttemptId());
            throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
          }
          providerGuard.requireNoActiveTransaction();
          event =
              provider.renew(
                  stored.getProviderSubscriptionId(),
                  stored.getPlan(),
                  stored.getExpectedPeriodStart(),
                  stored.getExpectedPeriodEnd(),
                  stored.getPaymentAttemptId());
          renewalRequests.markCharged(
              command.ownerId(), command.commandId(), stored.getAttemptId(), event);
        } else {
          throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
        }
      } else {
        providerGuard.requireNoActiveTransaction();
        event =
            provider.renew(
                stored.getProviderSubscriptionId(),
                stored.getPlan(),
                stored.getExpectedPeriodStart(),
                stored.getExpectedPeriodEnd(),
                stored.getPaymentAttemptId());
        renewalRequests.markCharged(command.ownerId(), command.commandId(), attemptId, event);
      }
    }
    try {
      EventProcessingResult result = events.apply(command.ownerId(), event);
      if (result.outcome() == EventProcessingOutcome.APPLIED
          || result.outcome() == EventProcessingOutcome.REPLAYED) {
        renewalRequests.complete(command.ownerId(), command.commandId(), stored.getAttemptId());
        return result;
      }
      renewalRequests.requireReconciliation(command.ownerId(), command.commandId());
      return new EventProcessingResult(
          EventProcessingOutcome.RECONCILIATION_REQUIRED,
          result.subscriptionId(),
          event.providerEventId());
    } catch (BusinessException exception) {
      renewalRequests.requireReconciliation(command.ownerId(), command.commandId());
      throw exception;
    }
  }

  public EventProcessingResult recoverRenewal(UUID ownerId, String commandId) {
    return renew(ownerId, commandId);
  }

  public EventProcessingResult failRenewal(UUID ownerId) {
    SubscriptionEntity occupying = requireRenewable(ownerId);
    providerGuard.requireNoActiveTransaction();
    return events.apply(
        ownerId,
        requireProvider()
            .failRenewal(
                occupying.getProviderSubscriptionId(),
                occupying.getPlan(),
                occupying.getCurrentPeriodStart(),
                occupying.getExpiresAt(),
                occupying.getExpiresAt()));
  }

  public EventProcessingResult refundFull(UUID ownerId, String originalTransactionId) {
    String providerSubscriptionId =
        providerSubscriptionIdForOriginal(ownerId, originalTransactionId);
    if (providerSubscriptionId == null) {
      return new EventProcessingResult(EventProcessingOutcome.UNRESOLVED, null, null);
    }
    providerGuard.requireNoActiveTransaction();
    PaymentProvider provider = requireProvider();
    return events.apply(
        ownerId,
        provider.refundFull(
            providerSubscriptionId,
            originalTransactionId,
            refundOccurredAt(ownerId, provider.fullRefundTransactionId(originalTransactionId))));
  }

  public EventProcessingResult refundPartial(
      UUID ownerId, String originalTransactionId, String refundRequestId, String amount) {
    String providerSubscriptionId =
        providerSubscriptionIdForOriginal(ownerId, originalTransactionId);
    if (providerSubscriptionId == null) {
      return new EventProcessingResult(EventProcessingOutcome.UNRESOLVED, null, null);
    }
    BigDecimal parsed = requirePositiveRefundAmount(amount);
    providerGuard.requireNoActiveTransaction();
    PaymentProvider provider = requireProvider();
    return events.apply(
        ownerId,
        provider.refundPartial(
            providerSubscriptionId,
            originalTransactionId,
            refundRequestId,
            parsed.toPlainString(),
            refundOccurredAt(
                ownerId,
                provider.partialRefundTransactionId(originalTransactionId, refundRequestId))));
  }

  public EventProcessingResult revoke(UUID ownerId) {
    SubscriptionEntity target = occupyingOrLatest(ownerId);
    providerGuard.requireNoActiveTransaction();
    PaymentProvider provider = requireProvider();
    return events.apply(
        ownerId,
        provider.revoke(
            target.getProviderSubscriptionId(),
            refundOccurredAt(
                ownerId, provider.revokeTransactionId(target.getProviderSubscriptionId()))));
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
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    if (!occupying.isAutoRenewEnabled()) {
      return new EventProcessingResult(EventProcessingOutcome.REPLAYED, occupying.getId(), null);
    }
    occupying.disableAutoRenewal(now);
    if (!occupying.isPendingPlanConfirmed()) {
      occupying.clearPendingPlanChange();
    }
    subscriptions.saveAndFlush(occupying);
    renewalRequests.cancelUnclaimed(ownerId);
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
    if (occupying.isLifetime()
        || occupying.isExpiredAt(now)
        || !occupying.occupiesEntitlementSlot()) {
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
    if (occupying.isExpiredAt(now) || !occupying.isAutoRenewEnabled()) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    occupying.applyConfirmedPlanIfDue(now);
    if (occupying.effectivePlanAt(now) == pendingPlan) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    if (occupying.isPendingPlanConfirmed()
        && occupying.getPendingPlanEffectiveAt() != null
        && now.isBefore(occupying.getPendingPlanEffectiveAt())) {
      if (pendingPlan.equals(occupying.getPendingPlan())) {
        return new EventProcessingResult(EventProcessingOutcome.REPLAYED, occupying.getId(), null);
      }
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    if (pendingPlan.equals(occupying.getPendingPlan())) {
      return new EventProcessingResult(EventProcessingOutcome.REPLAYED, occupying.getId(), null);
    }
    occupying.schedulePlanChange(pendingPlan, occupying.getExpiresAt(), now);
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

  private SubscriptionEntity requireRenewable(UUID ownerId) {
    SubscriptionEntity occupying =
        subscriptions
            .findOccupyingByOwnerId(ownerId)
            .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
    Instant now = clock.instant();
    if (occupying.isLifetime() || !occupying.isAutoRenewEnabled()) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    if (occupying.getExpiresAt() == null) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    Instant graceEnd = occupying.getExpiresAt().plus(GRACE);
    if (!now.isBefore(graceEnd) && occupying.isExpiredAt(now)) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    return occupying;
  }

  private SubscriptionEntity occupyingOrLatest(UUID ownerId) {
    return subscriptions
        .findOccupyingByOwnerId(ownerId)
        .or(
            () ->
                subscriptions.findByOwnerIdOrderByStartedAtDescIdDesc(ownerId).stream().findFirst())
        .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
  }

  private Instant refundOccurredAt(UUID ownerId, String providerTransactionId) {
    return transactions
        .findFirstByProviderAndProviderTransactionIdAndStatus(
            requireProvider().provider(),
            providerTransactionId,
            SubscriptionTransactionStatus.APPLIED)
        .filter(transaction -> transaction.getOwnerId().equals(ownerId))
        .map(SubscriptionTransactionEntity::getOccurredAt)
        .orElseGet(clock::instant);
  }

  private SubscriptionRenewalRequestEntity awaitChargedRenewal(UUID ownerId, String commandId) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
    long delayNanos = TimeUnit.MILLISECONDS.toNanos(10);
    long maxDelayNanos = TimeUnit.MILLISECONDS.toNanos(100);
    while (System.nanoTime() < deadline) {
      if (Thread.currentThread().isInterrupted()) {
        throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
      }
      SubscriptionRenewalRequestEntity stored = renewalRequests.awaitCharge(ownerId, commandId);
      if (stored.hasChargedMetadata()
          && (stored.getStatus() == RenewalRequestStatus.CHARGED
              || stored.getStatus() == RenewalRequestStatus.COMPLETED
              || stored.getStatus() == RenewalRequestStatus.RECONCILIATION_REQUIRED)) {
        return stored;
      }
      if (stored.getStatus() != RenewalRequestStatus.ACCEPTED) {
        throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
      }
      LockSupport.parkNanos(delayNanos);
      delayNanos = Math.min(delayNanos * 2, maxDelayNanos);
    }
    return renewalRequests.awaitCharge(ownerId, commandId);
  }

  private SubscriptionPurchaseRequestEntity awaitChargedRequest(UUID ownerId, String requestId) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
    long delayNanos = TimeUnit.MILLISECONDS.toNanos(10);
    long maxDelayNanos = TimeUnit.MILLISECONDS.toNanos(100);
    while (System.nanoTime() < deadline) {
      if (Thread.currentThread().isInterrupted()) {
        throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
      }
      SubscriptionPurchaseRequestEntity stored = purchaseRequests.awaitCharge(ownerId, requestId);
      if (stored.getStatus() == PurchaseRequestStatus.CHARGED
          || stored.getStatus() == PurchaseRequestStatus.COMPLETED
          || stored.getStatus() == PurchaseRequestStatus.RECONCILIATION_REQUIRED) {
        return stored;
      }
      if (stored.getStatus() != PurchaseRequestStatus.ACCEPTED) {
        throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
      }
      LockSupport.parkNanos(delayNanos);
      delayNanos = Math.min(delayNanos * 2, maxDelayNanos);
    }
    SubscriptionPurchaseRequestEntity stored = purchaseRequests.awaitCharge(ownerId, requestId);
    if (stored.getStatus() == PurchaseRequestStatus.CHARGED
        || stored.getStatus() == PurchaseRequestStatus.COMPLETED
        || stored.getStatus() == PurchaseRequestStatus.RECONCILIATION_REQUIRED) {
      return stored;
    }
    throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
  }

  private String providerSubscriptionIdForOriginal(UUID ownerId, String originalTransactionId) {
    SubscriptionProvider provider = requireProvider().provider();
    var owned =
        transactions.findFirstByProviderAndProviderTransactionIdAndOwnerId(
            provider, originalTransactionId, ownerId);
    if (owned.isEmpty()) {
      if (transactions
          .findFirstByProviderAndProviderTransactionId(provider, originalTransactionId)
          .isPresent()) {
        throw new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND);
      }
      return null;
    }
    return owned
        .filter(transaction -> transaction.getStatus() == SubscriptionTransactionStatus.APPLIED)
        .map(SubscriptionTransactionEntity::getSubscriptionId)
        .flatMap(subscriptionId -> subscriptions.findByIdAndOwnerId(subscriptionId, ownerId))
        .map(SubscriptionEntity::getProviderSubscriptionId)
        .orElse(null);
  }

  private static BigDecimal requirePositiveRefundAmount(String amount) {
    BigDecimal parsed;
    try {
      parsed = new BigDecimal(amount);
    } catch (NumberFormatException | NullPointerException exception) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    if (parsed.signum() <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    return parsed;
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

  private static Instant reservedAt(SubscriptionPurchaseRequestEntity stored) {
    return stored.getReservedAt();
  }
}
