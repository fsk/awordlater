package life.awordlater.subscription.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.config.PaymentProperties;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.entity.SubscriptionPurchaseRequestEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.EventProcessingResult;
import life.awordlater.subscription.model.PurchaseClaimResult;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.PurchaseRequestStatus;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import life.awordlater.subscription.repository.SubscriptionPurchaseRequestRepository;
import life.awordlater.subscription.repository.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SubscriptionPurchaseRequestService {

  private static final EnumSet<PurchaseRequestStatus> BLOCKING =
      EnumSet.of(
          PurchaseRequestStatus.ACCEPTED,
          PurchaseRequestStatus.CHARGED,
          PurchaseRequestStatus.RECONCILIATION_REQUIRED);

  private final AccountLockService accountLocks;
  private final SubscriptionPurchaseRequestRepository purchaseRequests;
  private final SubscriptionRepository subscriptions;
  private final PaymentProperties paymentProperties;
  private final Clock clock;

  @Transactional
  public SubscriptionPurchaseRequestEntity reserve(PurchaseRequest request) {
    accountLocks.lockRequired(request.ownerId());
    Instant now = clock.instant();
    reconcileStaleOccupancy(request.ownerId(), now);
    releaseExpiredUnclaimed(request.ownerId(), now);
    return purchaseRequests
        .findByOwnerIdAndRequestId(request.ownerId(), request.requestId())
        .map(existing -> reuse(existing, request, now))
        .orElseGet(() -> create(request, now));
  }

  @Transactional
  public SubscriptionPurchaseRequestEntity require(UUID ownerId, String requestId) {
    accountLocks.lockRequired(ownerId);
    return purchaseRequests
        .findByOwnerIdAndRequestId(ownerId, requestId)
        .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
  }

  @Transactional
  public PurchaseClaimResult claim(UUID ownerId, String requestId, UUID attemptId) {
    accountLocks.lockRequired(ownerId);
    SubscriptionPurchaseRequestEntity stored = requireLocked(ownerId, requestId);
    PurchaseClaimResult result = stored.claim(attemptId, clock.instant());
    if (result == PurchaseClaimResult.ACQUIRED) {
      purchaseRequests.save(stored);
    }
    return result;
  }

  @Transactional
  public void markCharged(
      UUID ownerId, String requestId, UUID attemptId, VerifiedPaymentEvent event) {
    accountLocks.lockRequired(ownerId);
    SubscriptionPurchaseRequestEntity stored = requireLocked(ownerId, requestId);
    if (stored.getStatus() == PurchaseRequestStatus.ACCEPTED) {
      stored.markCharged(attemptId, event);
      purchaseRequests.save(stored);
    }
  }

  @Transactional
  public void complete(UUID ownerId, String requestId, UUID attemptId, UUID subscriptionId) {
    if (subscriptionId == null) {
      return;
    }
    accountLocks.lockRequired(ownerId);
    purchaseRequests
        .findByOwnerIdAndRequestId(ownerId, requestId)
        .ifPresent(
            stored -> {
              if (!attemptId.equals(stored.getAttemptId())) {
                return;
              }
              stored.markCompleted(subscriptionId);
              purchaseRequests.save(stored);
            });
  }

  @Transactional
  public void requireReconciliation(UUID ownerId, String requestId) {
    accountLocks.lockRequired(ownerId);
    purchaseRequests
        .findByOwnerIdAndRequestId(ownerId, requestId)
        .ifPresent(
            stored -> {
              stored.markReconciliationRequired();
              purchaseRequests.save(stored);
            });
  }

  @Transactional
  public void fail(UUID ownerId, String requestId, UUID attemptId) {
    accountLocks.lockRequired(ownerId);
    purchaseRequests
        .findByOwnerIdAndRequestId(ownerId, requestId)
        .ifPresent(
            stored -> {
              stored.markFailed(attemptId);
              purchaseRequests.save(stored);
            });
  }

  @Transactional(readOnly = true)
  public SubscriptionPurchaseRequestEntity awaitCharge(UUID ownerId, String requestId) {
    return purchaseRequests
        .findByOwnerIdAndRequestId(ownerId, requestId)
        .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
  }

  public EventProcessingResult completedReplay(SubscriptionPurchaseRequestEntity stored) {
    return new EventProcessingResult(
        EventProcessingOutcome.REPLAYED, stored.getSubscriptionId(), stored.getProviderEventId());
  }

  private SubscriptionPurchaseRequestEntity reuse(
      SubscriptionPurchaseRequestEntity existing, PurchaseRequest request, Instant now) {
    if (!existing.sameFingerprint(request.fingerprint())) {
      throw new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    }
    if (existing.getStatus() == PurchaseRequestStatus.FAILED) {
      requireNoBlockingReservation(request);
      requireEligible(request, now);
      existing.reopenFailed(now, now.plus(paymentProperties.mock().reservationTimeout()));
      return purchaseRequests.save(existing);
    }
    return existing;
  }

  private SubscriptionPurchaseRequestEntity create(PurchaseRequest request, Instant now) {
    requireNoBlockingReservation(request);
    requireEligible(request, now);
    Duration timeout = paymentProperties.mock().reservationTimeout();
    SubscriptionPurchaseRequestEntity created =
        SubscriptionPurchaseRequestEntity.accept(
            request.ownerId(),
            request.requestId(),
            request.plan(),
            SubscriptionProvider.MOCK,
            request.fingerprint(),
            now,
            now.plus(timeout));
    return purchaseRequests.save(created);
  }

  private void requireNoBlockingReservation(PurchaseRequest request) {
    boolean blocked =
        purchaseRequests.findByOwnerIdAndStatusIn(request.ownerId(), BLOCKING).stream()
            .anyMatch(existing -> !existing.getRequestId().equals(request.requestId()));
    if (blocked) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
  }

  private void requireEligible(PurchaseRequest request, Instant now) {
    SubscriptionEntity occupying =
        subscriptions.findOccupyingByOwnerId(request.ownerId()).orElse(null);
    if (!PurchaseEligibilityPolicy.allows(occupying, request.plan(), now)) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
  }

  private void reconcileStaleOccupancy(UUID ownerId, Instant now) {
    subscriptions
        .findOccupyingByOwnerId(ownerId)
        .ifPresent(
            occupying -> {
              if (occupying.isExpiredAt(now)) {
                occupying.expire(now);
                subscriptions.saveAndFlush(occupying);
              }
            });
  }

  private void releaseExpiredUnclaimed(UUID ownerId, Instant now) {
    purchaseRequests
        .findByOwnerIdAndStatusIn(ownerId, EnumSet.of(PurchaseRequestStatus.ACCEPTED))
        .stream()
        .filter(request -> request.unclaimedExpired(now))
        .forEach(
            request -> {
              request.markFailed();
              purchaseRequests.save(request);
            });
  }

  private SubscriptionPurchaseRequestEntity requireLocked(UUID ownerId, String requestId) {
    return purchaseRequests
        .findByOwnerIdAndRequestId(ownerId, requestId)
        .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
  }
}
