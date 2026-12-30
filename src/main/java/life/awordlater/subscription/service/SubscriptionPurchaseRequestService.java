package life.awordlater.subscription.service;

import java.util.EnumSet;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.entity.SubscriptionPurchaseRequestEntity;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.PurchaseRequestStatus;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import life.awordlater.subscription.repository.SubscriptionPurchaseRequestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SubscriptionPurchaseRequestService {

  private final AccountLockService accountLocks;
  private final SubscriptionPurchaseRequestRepository purchaseRequests;

  @Transactional
  public SubscriptionPurchaseRequestEntity accept(PurchaseRequest request) {
    accountLocks.lockRequired(request.ownerId());
    return purchaseRequests
        .findByOwnerIdAndRequestId(request.ownerId(), request.requestId())
        .map(existing -> reuse(existing, request))
        .orElseGet(() -> create(request));
  }

  @Transactional
  public SubscriptionPurchaseRequestEntity require(UUID ownerId, String requestId) {
    accountLocks.lockRequired(ownerId);
    return purchaseRequests
        .findByOwnerIdAndRequestId(ownerId, requestId)
        .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
  }

  @Transactional
  public void markCharged(UUID ownerId, String requestId, VerifiedPaymentEvent event) {
    accountLocks.lockRequired(ownerId);
    SubscriptionPurchaseRequestEntity stored =
        purchaseRequests
            .findByOwnerIdAndRequestId(ownerId, requestId)
            .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
    if (stored.getStatus() == PurchaseRequestStatus.ACCEPTED) {
      stored.markCharged(event);
      purchaseRequests.save(stored);
    }
  }

  @Transactional
  public void complete(UUID ownerId, String requestId, UUID subscriptionId) {
    if (subscriptionId == null) {
      return;
    }
    accountLocks.lockRequired(ownerId);
    purchaseRequests
        .findByOwnerIdAndRequestId(ownerId, requestId)
        .ifPresent(
            stored -> {
              stored.markCompleted(subscriptionId);
              purchaseRequests.save(stored);
            });
  }

  @Transactional
  public void fail(UUID ownerId, String requestId) {
    accountLocks.lockRequired(ownerId);
    purchaseRequests
        .findByOwnerIdAndRequestId(ownerId, requestId)
        .ifPresent(
            stored -> {
              stored.markFailed();
              purchaseRequests.save(stored);
            });
  }

  private SubscriptionPurchaseRequestEntity reuse(
      SubscriptionPurchaseRequestEntity existing, PurchaseRequest request) {
    if (!existing.sameFingerprint(request.fingerprint())) {
      throw new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    }
    if (existing.getStatus() == PurchaseRequestStatus.FAILED) {
      existing.reopenFailed();
      return purchaseRequests.save(existing);
    }
    return existing;
  }

  private SubscriptionPurchaseRequestEntity create(PurchaseRequest request) {
    boolean blocked =
        purchaseRequests
            .findByOwnerIdAndStatusIn(
                request.ownerId(),
                EnumSet.of(PurchaseRequestStatus.ACCEPTED, PurchaseRequestStatus.CHARGED))
            .stream()
            .anyMatch(existing -> !existing.getRequestId().equals(request.requestId()));
    if (blocked) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    return purchaseRequests.save(
        SubscriptionPurchaseRequestEntity.accept(
            request.ownerId(),
            request.requestId(),
            request.plan(),
            SubscriptionProvider.MOCK,
            request.fingerprint()));
  }
}
