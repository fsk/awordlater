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
import life.awordlater.subscription.entity.SubscriptionRenewalRequestEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.EventProcessingResult;
import life.awordlater.subscription.model.MockBillingCalendar;
import life.awordlater.subscription.model.PurchaseClaimResult;
import life.awordlater.subscription.model.RenewalCommand;
import life.awordlater.subscription.model.RenewalRequestStatus;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import life.awordlater.subscription.repository.SubscriptionRenewalRequestRepository;
import life.awordlater.subscription.repository.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SubscriptionRenewalRequestService {

  private static final Duration GRACE = Duration.ofHours(72);

  private static final EnumSet<RenewalRequestStatus> BLOCKING =
      EnumSet.of(
          RenewalRequestStatus.ACCEPTED,
          RenewalRequestStatus.CHARGED,
          RenewalRequestStatus.RECONCILIATION_REQUIRED,
          RenewalRequestStatus.PROVIDER_OUTCOME_UNKNOWN);

  private static final EnumSet<RenewalRequestStatus> AUTHORIZED =
      EnumSet.of(
          RenewalRequestStatus.ACCEPTED,
          RenewalRequestStatus.CHARGED,
          RenewalRequestStatus.COMPLETED,
          RenewalRequestStatus.RECONCILIATION_REQUIRED,
          RenewalRequestStatus.PROVIDER_OUTCOME_UNKNOWN);

  private final AccountLockService accountLocks;
  private final SubscriptionRenewalRequestRepository renewalRequests;
  private final SubscriptionRepository subscriptions;
  private final PaidCoverageReader paidCoverage;
  private final PaymentProperties paymentProperties;
  private final Clock clock;

  @Transactional
  public RenewalCommand capture(UUID ownerId) {
    accountLocks.lockRequired(ownerId);
    Instant now = clock.instant();
    SubscriptionEntity occupying = requireRenewable(ownerId, now);
    Instant periodStart = occupying.getExpiresAt();
    SubscriptionPlan nextPlan =
        occupying.getPendingPlan() == null ? occupying.getPlan() : occupying.getPendingPlan();
    Instant periodEnd =
        occupying.getPendingPlan() == null
            ? MockBillingCalendar.nextPeriodEnd(
                nextPlan, occupying.getBillingAnchorAt(), occupying.getExpiresAt())
            : MockBillingCalendar.firstPeriodEnd(nextPlan, periodStart);
    int refundedAttempts =
        paidCoverage.fullyRefundedPaymentCount(occupying.getId(), periodStart, periodEnd);
    String commandId =
        RenewalPaymentAttempt.commandIdentity(
            occupying.getProviderSubscriptionId(), periodEnd, refundedAttempts);
    return new RenewalCommand(ownerId, commandId, periodStart, periodEnd, nextPlan);
  }

  @Transactional
  public SubscriptionRenewalRequestEntity reserve(RenewalCommand command) {
    accountLocks.lockRequired(command.ownerId());
    Instant now = clock.instant();
    releaseExpiredUnclaimed(command.ownerId(), now);
    return renewalRequests
        .findByOwnerIdAndCommandId(command.ownerId(), command.commandId())
        .map(existing -> reuse(existing, command))
        .orElseGet(() -> create(command, now));
  }

  @Transactional
  public SubscriptionRenewalRequestEntity require(UUID ownerId, String commandId) {
    accountLocks.lockRequired(ownerId);
    return renewalRequests
        .findByOwnerIdAndCommandId(ownerId, commandId)
        .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
  }

  @Transactional
  public PurchaseClaimResult claim(UUID ownerId, String commandId, UUID attemptId) {
    accountLocks.lockRequired(ownerId);
    SubscriptionRenewalRequestEntity stored = requireLocked(ownerId, commandId);
    PurchaseClaimResult result = stored.claim(attemptId, clock.instant());
    if (result == PurchaseClaimResult.ACQUIRED) {
      renewalRequests.save(stored);
    }
    return result;
  }

  @Transactional
  public void markCharged(
      UUID ownerId, String commandId, UUID attemptId, VerifiedPaymentEvent event) {
    accountLocks.lockRequired(ownerId);
    SubscriptionRenewalRequestEntity stored = requireLocked(ownerId, commandId);
    stored.markCharged(attemptId, event);
    renewalRequests.save(stored);
  }

  @Transactional
  public void markProviderOutcomeUnknown(UUID ownerId, String commandId, UUID attemptId) {
    accountLocks.lockRequired(ownerId);
    SubscriptionRenewalRequestEntity stored = requireLocked(ownerId, commandId);
    stored.markProviderOutcomeUnknown(attemptId);
    renewalRequests.save(stored);
  }

  @Transactional
  public void complete(UUID ownerId, String commandId, UUID attemptId) {
    accountLocks.lockRequired(ownerId);
    renewalRequests
        .findByOwnerIdAndCommandId(ownerId, commandId)
        .ifPresent(
            stored -> {
              if (!attemptId.equals(stored.getAttemptId())) {
                return;
              }
              stored.markCompleted();
              renewalRequests.save(stored);
            });
  }

  @Transactional
  public void requireReconciliation(UUID ownerId, String commandId) {
    accountLocks.lockRequired(ownerId);
    renewalRequests
        .findByOwnerIdAndCommandId(ownerId, commandId)
        .ifPresent(
            stored -> {
              stored.markReconciliationRequired();
              renewalRequests.save(stored);
            });
  }

  @Transactional
  public void cancelUnclaimed(UUID ownerId) {
    accountLocks.lockRequired(ownerId);
    renewalRequests
        .findByOwnerIdAndStatusIn(ownerId, EnumSet.of(RenewalRequestStatus.ACCEPTED))
        .stream()
        .filter(request -> request.getClaimedAt() == null)
        .forEach(
            request -> {
              request.markCancelled();
              renewalRequests.save(request);
            });
  }

  @Transactional(readOnly = true)
  public SubscriptionRenewalRequestEntity awaitCharge(UUID ownerId, String commandId) {
    return renewalRequests
        .findByOwnerIdAndCommandId(ownerId, commandId)
        .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
  }

  @Transactional(readOnly = true)
  public boolean authorizedRenewal(UUID ownerId, VerifiedPaymentEvent event) {
    if (event.providerSubscriptionId() == null
        || event.periodStart() == null
        || event.periodEnd() == null) {
      return false;
    }
    return renewalRequests
        .findFirstByOwnerIdAndProviderSubscriptionIdAndExpectedPeriodStartAndExpectedPeriodEndAndStatusIn(
            ownerId,
            event.providerSubscriptionId(),
            event.periodStart(),
            event.periodEnd(),
            AUTHORIZED)
        .filter(SubscriptionRenewalRequestEntity::authorizedCharge)
        .isPresent();
  }

  public EventProcessingResult completedReplay(SubscriptionRenewalRequestEntity stored) {
    return new EventProcessingResult(
        EventProcessingOutcome.REPLAYED, stored.getSubscriptionId(), stored.getProviderEventId());
  }

  private SubscriptionRenewalRequestEntity reuse(
      SubscriptionRenewalRequestEntity existing, RenewalCommand command) {
    if (!existing.sameFingerprint(command.fingerprint())) {
      throw new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    }
    if (existing.getStatus() == RenewalRequestStatus.CANCELLED
        || existing.getStatus() == RenewalRequestStatus.FAILED) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    return existing;
  }

  private SubscriptionRenewalRequestEntity create(RenewalCommand command, Instant now) {
    requireNoBlockingReservation(command);
    SubscriptionEntity occupying = requireRenewable(command.ownerId(), now);
    if (!occupying.getExpiresAt().equals(command.expectedPeriodStart())) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    SubscriptionPlan nextPlan =
        occupying.getPendingPlan() == null ? occupying.getPlan() : occupying.getPendingPlan();
    if (nextPlan != command.plan()) {
      throw new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    }
    Instant periodEnd =
        occupying.getPendingPlan() == null
            ? MockBillingCalendar.nextPeriodEnd(
                nextPlan, occupying.getBillingAnchorAt(), occupying.getExpiresAt())
            : MockBillingCalendar.firstPeriodEnd(nextPlan, command.expectedPeriodStart());
    if (!periodEnd.equals(command.expectedPeriodEnd())) {
      throw new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    }
    int refundedAttempts =
        paidCoverage.fullyRefundedPaymentCount(
            occupying.getId(), command.expectedPeriodStart(), command.expectedPeriodEnd());
    String paymentAttemptId =
        RenewalPaymentAttempt.identity(
            occupying.getProviderSubscriptionId(), command.expectedPeriodEnd(), refundedAttempts);
    Duration timeout = paymentProperties.mock().reservationTimeout();
    SubscriptionRenewalRequestEntity created =
        SubscriptionRenewalRequestEntity.accept(
            command.ownerId(),
            command.commandId(),
            occupying.getId(),
            occupying.getProvider(),
            occupying.getProviderSubscriptionId(),
            command.plan(),
            command.expectedPeriodStart(),
            command.expectedPeriodEnd(),
            paymentAttemptId,
            command.fingerprint(),
            now,
            now.plus(timeout));
    return renewalRequests.save(created);
  }

  private void requireNoBlockingReservation(RenewalCommand command) {
    boolean blocked =
        renewalRequests.findByOwnerIdAndStatusIn(command.ownerId(), BLOCKING).stream()
            .anyMatch(existing -> !existing.getCommandId().equals(command.commandId()));
    if (blocked) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
  }

  private SubscriptionEntity requireRenewable(UUID ownerId, Instant now) {
    SubscriptionEntity occupying =
        subscriptions
            .findOccupyingByOwnerId(ownerId)
            .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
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

  private void releaseExpiredUnclaimed(UUID ownerId, Instant now) {
    renewalRequests
        .findByOwnerIdAndStatusIn(ownerId, EnumSet.of(RenewalRequestStatus.ACCEPTED))
        .stream()
        .filter(request -> request.unclaimedExpired(now))
        .forEach(
            request -> {
              request.markFailed(request.getAttemptId());
              renewalRequests.save(request);
            });
  }

  private SubscriptionRenewalRequestEntity requireLocked(UUID ownerId, String commandId) {
    return renewalRequests
        .findByOwnerIdAndCommandId(ownerId, commandId)
        .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
  }
}
