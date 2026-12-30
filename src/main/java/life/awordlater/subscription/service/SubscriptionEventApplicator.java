package life.awordlater.subscription.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.entity.SubscriptionTransactionEntity;
import life.awordlater.subscription.model.EventProcessingOutcome;
import life.awordlater.subscription.model.EventProcessingResult;
import life.awordlater.subscription.model.MockBillingCalendar;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionStatus;
import life.awordlater.subscription.model.SubscriptionTransactionStatus;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import life.awordlater.subscription.repository.SubscriptionRepository;
import life.awordlater.subscription.repository.SubscriptionTransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SubscriptionEventApplicator {

  static final Duration GRACE = Duration.ofHours(72);

  private static final Set<SubscriptionEventType> PAYMENT_EVENTS =
      EnumSet.of(
          SubscriptionEventType.PURCHASE_SUCCEEDED,
          SubscriptionEventType.LIFETIME_ACTIVATED,
          SubscriptionEventType.RENEWAL_SUCCEEDED);

  private final AccountLockService accountLocks;
  private final SubscriptionRepository subscriptions;
  private final SubscriptionTransactionRepository transactions;
  private final SubscriptionHistoryWriter history;
  private final Clock clock;

  @Transactional
  public EventProcessingResult apply(UUID ownerId, VerifiedPaymentEvent event) {
    accountLocks.lockRequired(ownerId);
    Instant now = clock.instant();
    var existing =
        transactions.findByProviderAndProviderEventId(event.provider(), event.providerEventId());
    if (existing.isPresent()) {
      return replayOrConflict(ownerId, event, existing.get());
    }
    reconcileStale(ownerId, now, event);
    return switch (event.eventType()) {
      case PURCHASE_SUCCEEDED, LIFETIME_ACTIVATED -> purchase(ownerId, event, now);
      case PURCHASE_FAILED -> failedPurchase(ownerId, event, now);
      case RENEWAL_SUCCEEDED -> renew(ownerId, event, now);
      case RENEWAL_FAILED -> failRenewal(ownerId, event, now);
      case REFUND_FULL -> refundFull(ownerId, event, now);
      case REFUND_PARTIAL -> refundPartial(ownerId, event, now);
      case REVOKED -> revoke(ownerId, event, now);
      default -> ignored(ownerId, event, now);
    };
  }

  @Transactional
  public EventProcessingResult replayExisting(UUID ownerId, VerifiedPaymentEvent event) {
    accountLocks.lockRequired(ownerId);
    SubscriptionTransactionEntity stored =
        transactions
            .findByProviderAndProviderEventId(event.provider(), event.providerEventId())
            .orElseThrow(() -> new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT));
    return replayOrConflict(ownerId, event, stored);
  }

  private EventProcessingResult replayOrConflict(
      UUID ownerId, VerifiedPaymentEvent event, SubscriptionTransactionEntity stored) {
    if (!stored.getOwnerId().equals(ownerId)) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND);
    }
    if (stored.sameFingerprint(event.fingerprint())
        && Objects.equals(
            stored.getOriginalProviderTransactionId(), event.originalProviderTransactionId())) {
      return new EventProcessingResult(
          EventProcessingOutcome.REPLAYED, stored.getSubscriptionId(), event.providerEventId());
    }
    throw new BusinessException(ErrorCode.EVENT_PAYLOAD_CONFLICT);
  }

  private void reconcileStale(UUID ownerId, Instant now, VerifiedPaymentEvent event) {
    subscriptions
        .findOccupyingByOwnerId(ownerId)
        .ifPresent(
            occupying -> {
              if (!occupying.isExpiredAt(now)) {
                return;
              }
              if (lateRenewalMayApply(occupying, now, event)
                  || lateRenewalFailureMayApply(occupying, now, event)) {
                return;
              }
              occupying.expire(now);
              subscriptions.saveAndFlush(occupying);
              history.internal(
                  ownerId,
                  occupying.getId(),
                  occupying.getProvider(),
                  SubscriptionEventType.EXPIRED,
                  occupying.getPlan(),
                  now,
                  now);
            });
  }

  private boolean lateRenewalMayApply(
      SubscriptionEntity occupying, Instant now, VerifiedPaymentEvent event) {
    if (event.eventType() != SubscriptionEventType.RENEWAL_SUCCEEDED) {
      return false;
    }
    if (occupying.getProviderSubscriptionId() == null
        || !occupying.getProviderSubscriptionId().equals(event.providerSubscriptionId())) {
      return false;
    }
    if (!occupying.isAutoRenewEnabled() || occupying.getExpiresAt() == null) {
      return false;
    }
    Instant graceEnd = occupying.getExpiresAt().plus(GRACE);
    return now.isBefore(graceEnd);
  }

  private boolean lateRenewalFailureMayApply(
      SubscriptionEntity occupying, Instant now, VerifiedPaymentEvent event) {
    if (event.eventType() != SubscriptionEventType.RENEWAL_FAILED) {
      return false;
    }
    if (occupying.getProviderSubscriptionId() == null
        || !occupying.getProviderSubscriptionId().equals(event.providerSubscriptionId())) {
      return false;
    }
    if (!occupying.isAutoRenewEnabled() || occupying.getExpiresAt() == null) {
      return false;
    }
    return now.isBefore(occupying.getExpiresAt().plus(GRACE));
  }

  private EventProcessingResult purchase(UUID ownerId, VerifiedPaymentEvent event, Instant now) {
    var occupying = subscriptions.findOccupyingByOwnerId(ownerId);
    if (event.plan() == SubscriptionPlan.LIFETIME
        || event.eventType() == SubscriptionEventType.LIFETIME_ACTIVATED) {
      return activateLifetime(ownerId, event, now, occupying.orElse(null));
    }
    if (occupying.isPresent()) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    Instant periodStart = event.periodStart() == null ? now : event.periodStart();
    Instant periodEnd =
        event.periodEnd() == null
            ? MockBillingCalendar.firstPeriodEnd(event.plan(), periodStart)
            : event.periodEnd();
    SubscriptionEntity created =
        event.plan() == SubscriptionPlan.YEARLY
            ? SubscriptionEntity.yearly(
                ownerId, event.provider(), event.providerSubscriptionId(), periodStart, periodEnd)
            : SubscriptionEntity.monthly(
                ownerId, event.provider(), event.providerSubscriptionId(), periodStart, periodEnd);
    subscriptions.saveAndFlush(created);
    history.provider(
        ownerId, created.getId(), event, SubscriptionTransactionStatus.APPLIED, now, null);
    return applied(created.getId(), event);
  }

  private EventProcessingResult activateLifetime(
      UUID ownerId, VerifiedPaymentEvent event, Instant now, SubscriptionEntity occupying) {
    if (occupying != null && occupying.isLifetime()) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_CONFLICT);
    }
    UUID replacedId = null;
    if (occupying != null) {
      occupying.markSuperseded();
      subscriptions.saveAndFlush(occupying);
      replacedId = occupying.getId();
    }
    Instant startedAt = event.periodStart() == null ? now : event.periodStart();
    SubscriptionEntity lifetime =
        SubscriptionEntity.lifetime(
            ownerId, event.provider(), event.providerSubscriptionId(), startedAt);
    if (replacedId != null) {
      lifetime.linkReplacement(replacedId);
    }
    subscriptions.saveAndFlush(lifetime);
    history.provider(
        ownerId, lifetime.getId(), event, SubscriptionTransactionStatus.APPLIED, now, null);
    return applied(lifetime.getId(), event);
  }

  private EventProcessingResult failedPurchase(
      UUID ownerId, VerifiedPaymentEvent event, Instant now) {
    history.provider(ownerId, null, event, SubscriptionTransactionStatus.FAILED, now, null);
    return new EventProcessingResult(EventProcessingOutcome.APPLIED, null, event.providerEventId());
  }

  private EventProcessingResult renew(UUID ownerId, VerifiedPaymentEvent event, Instant now) {
    SubscriptionEntity subscription = findOwnedProviderSubscription(ownerId, event);
    if (subscription == null) {
      return unresolved(event);
    }
    if (subscription.isLifetime()
        || subscription.getStatus() == SubscriptionStatus.REFUNDED
        || subscription.getStatus() == SubscriptionStatus.REVOKED
        || subscription.getStatus() == SubscriptionStatus.SUPERSEDED
        || subscription.getStatus() == SubscriptionStatus.EXPIRED
        || !subscription.isAutoRenewEnabled()) {
      return ignored(ownerId, event, now, subscription.getId());
    }
    Instant currentEnd = subscription.getExpiresAt();
    if (event.periodEnd() != null && currentEnd != null && !event.periodEnd().isAfter(currentEnd)) {
      return ignored(ownerId, event, now, subscription.getId());
    }
    Instant graceEnd = currentEnd == null ? null : currentEnd.plus(GRACE);
    if (subscription.getStatus() == SubscriptionStatus.GRACE_PERIOD
        && (subscription.getGracePeriodUntil() == null
            || !now.isBefore(subscription.getGracePeriodUntil()))) {
      return ignored(ownerId, event, now, subscription.getId());
    }
    if (subscription.getStatus() == SubscriptionStatus.ACTIVE
        && currentEnd != null
        && !now.isBefore(currentEnd)
        && (graceEnd == null || !now.isBefore(graceEnd))) {
      return ignored(ownerId, event, now, subscription.getId());
    }
    SubscriptionPlan nextPlan =
        subscription.getPendingPlan() == null
            ? subscription.getPlan()
            : subscription.getPendingPlan();
    Instant periodStart = currentEnd;
    Instant periodEnd =
        subscription.getPendingPlan() == null
            ? MockBillingCalendar.nextPeriodEnd(
                nextPlan, subscription.getBillingAnchorAt(), currentEnd)
            : MockBillingCalendar.firstPeriodEnd(nextPlan, periodStart);
    if (event.periodStart() != null && !event.periodStart().equals(periodStart)) {
      return ignored(ownerId, event, now, subscription.getId());
    }
    if (event.periodEnd() != null && event.periodEnd().isBefore(periodEnd)) {
      periodEnd = event.periodEnd();
    }
    subscription.renew(periodStart, periodEnd, nextPlan);
    subscriptions.saveAndFlush(subscription);
    history.provider(
        ownerId, subscription.getId(), event, SubscriptionTransactionStatus.APPLIED, now, null);
    return applied(subscription.getId(), event);
  }

  private EventProcessingResult failRenewal(UUID ownerId, VerifiedPaymentEvent event, Instant now) {
    SubscriptionEntity subscription = findOwnedProviderSubscription(ownerId, event);
    if (subscription == null) {
      return unresolved(event);
    }
    if (subscription.isLifetime()
        || !subscription.isAutoRenewEnabled()
        || subscription.getStatus() == SubscriptionStatus.SUPERSEDED
        || subscription.getStatus() == SubscriptionStatus.EXPIRED
        || subscription.getStatus() == SubscriptionStatus.REFUNDED
        || subscription.getStatus() == SubscriptionStatus.REVOKED) {
      return ignored(ownerId, event, now, subscription.getId());
    }
    if (event.periodEnd() != null
        && subscription.getExpiresAt() != null
        && subscription.getExpiresAt().isAfter(event.periodEnd())) {
      return ignored(ownerId, event, now, subscription.getId());
    }
    Instant graceUntil = subscription.getExpiresAt().plus(GRACE);
    if (!now.isBefore(graceUntil)) {
      return ignored(ownerId, event, now, subscription.getId());
    }
    if (subscription.getStatus() == SubscriptionStatus.ACTIVE) {
      subscription.enterGracePeriod(graceUntil);
    } else if (subscription.getStatus() == SubscriptionStatus.GRACE_PERIOD) {
      subscription.enterGracePeriod(subscription.getGracePeriodUntil());
    }
    subscriptions.saveAndFlush(subscription);
    history.provider(
        ownerId, subscription.getId(), event, SubscriptionTransactionStatus.APPLIED, now, null);
    return applied(subscription.getId(), event);
  }

  private EventProcessingResult refundFull(UUID ownerId, VerifiedPaymentEvent event, Instant now) {
    SubscriptionTransactionEntity original = findOriginalPayment(event);
    if (original == null) {
      return unresolved(event);
    }
    if (!original.getOwnerId().equals(ownerId)) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND);
    }
    SubscriptionEntity subscription =
        subscriptions
            .findByIdAndOwnerId(original.getSubscriptionId(), ownerId)
            .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
    if (subscription.getStatus() == SubscriptionStatus.REFUNDED) {
      return ignored(ownerId, event, now, subscription.getId());
    }
    BigDecimal already = refundedAmount(original);
    if (original.getAmount() == null) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    BigDecimal remaining = original.getAmount().subtract(already);
    if (remaining.signum() <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    boolean latestPayment = isLatestPayment(subscription.getId(), original);
    if (latestPayment) {
      subscription.refundIncludingSuperseded(now);
      subscriptions.saveAndFlush(subscription);
    }
    history.refund(ownerId, subscription.getId(), event, remaining, now, original.getId());
    if (latestPayment
        && subscription.isLifetime()
        && subscription.getReplacesSubscriptionId() != null) {
      restorePrevious(ownerId, subscription, now);
    }
    return applied(subscription.getId(), event);
  }

  private void restorePrevious(UUID ownerId, SubscriptionEntity lifetime, Instant now) {
    SubscriptionEntity previous =
        subscriptions
            .findByIdAndOwnerId(lifetime.getReplacesSubscriptionId(), ownerId)
            .orElseThrow(() -> new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND));
    if (previous.getStatus() != SubscriptionStatus.SUPERSEDED) {
      return;
    }
    if (previous.getExpiresAt() == null || !now.isBefore(previous.getExpiresAt())) {
      return;
    }
    previous.restoreAfterLifetimeRefund(now);
    subscriptions.saveAndFlush(previous);
    history.internal(
        ownerId,
        previous.getId(),
        previous.getProvider(),
        SubscriptionEventType.PREVIOUS_SUBSCRIPTION_RESTORED,
        previous.getPlan(),
        now,
        now);
  }

  private EventProcessingResult refundPartial(
      UUID ownerId, VerifiedPaymentEvent event, Instant now) {
    SubscriptionTransactionEntity original = findOriginalPayment(event);
    if (original == null) {
      return unresolved(event);
    }
    if (!original.getOwnerId().equals(ownerId)) {
      throw new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND);
    }
    if (event.amount() == null || event.amount().signum() <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    if (original.getCurrency() != null
        && event.currency() != null
        && !original.getCurrency().equals(event.currency())) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    if (original.getAmount() == null) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    BigDecimal already = refundedAmount(original);
    if (already.add(event.amount()).compareTo(original.getAmount()) > 0) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    history.refund(
        ownerId, original.getSubscriptionId(), event, event.amount(), now, original.getId());
    return applied(original.getSubscriptionId(), event);
  }

  private EventProcessingResult revoke(UUID ownerId, VerifiedPaymentEvent event, Instant now) {
    SubscriptionEntity subscription = findOwnedProviderSubscription(ownerId, event);
    if (subscription == null) {
      return unresolved(event);
    }
    if (subscription.getStatus() == SubscriptionStatus.REVOKED) {
      history.provider(
          ownerId, subscription.getId(), event, SubscriptionTransactionStatus.APPLIED, now, null);
      return applied(subscription.getId(), event);
    }
    subscription.revokeIncludingSuperseded(now);
    subscriptions.saveAndFlush(subscription);
    history.provider(
        ownerId, subscription.getId(), event, SubscriptionTransactionStatus.APPLIED, now, null);
    return applied(subscription.getId(), event);
  }

  private EventProcessingResult ignored(UUID ownerId, VerifiedPaymentEvent event, Instant now) {
    history.provider(ownerId, null, event, SubscriptionTransactionStatus.IGNORED, now, null);
    return new EventProcessingResult(EventProcessingOutcome.IGNORED, null, event.providerEventId());
  }

  private EventProcessingResult ignored(
      UUID ownerId, VerifiedPaymentEvent event, Instant now, UUID subscriptionId) {
    history.provider(
        ownerId, subscriptionId, event, SubscriptionTransactionStatus.IGNORED, now, null);
    return new EventProcessingResult(
        EventProcessingOutcome.IGNORED, subscriptionId, event.providerEventId());
  }

  private static EventProcessingResult unresolved(VerifiedPaymentEvent event) {
    return new EventProcessingResult(
        EventProcessingOutcome.UNRESOLVED, null, event.providerEventId());
  }

  private SubscriptionEntity findOwnedProviderSubscription(
      UUID ownerId, VerifiedPaymentEvent event) {
    if (event.providerSubscriptionId() == null) {
      return null;
    }
    return subscriptions
        .findByProviderAndProviderSubscriptionId(event.provider(), event.providerSubscriptionId())
        .map(
            subscription -> {
              if (!subscription.getOwnerId().equals(ownerId)) {
                throw new BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND);
              }
              return subscription;
            })
        .orElse(null);
  }

  private SubscriptionTransactionEntity findOriginalPayment(VerifiedPaymentEvent event) {
    if (event.originalProviderTransactionId() == null) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    return transactions
        .findByProviderAndProviderTransactionIdAndEventType(
            event.provider(),
            event.originalProviderTransactionId(),
            SubscriptionEventType.PURCHASE_SUCCEEDED)
        .or(
            () ->
                transactions.findByProviderAndProviderTransactionIdAndEventType(
                    event.provider(),
                    event.originalProviderTransactionId(),
                    SubscriptionEventType.LIFETIME_ACTIVATED))
        .or(
            () ->
                transactions.findByProviderAndProviderTransactionIdAndEventType(
                    event.provider(),
                    event.originalProviderTransactionId(),
                    SubscriptionEventType.RENEWAL_SUCCEEDED))
        .orElse(null);
  }

  private boolean isLatestPayment(UUID subscriptionId, SubscriptionTransactionEntity original) {
    return transactions
        .findFirstBySubscriptionIdAndStatusAndEventTypeInOrderByOccurredAtDescRecordedAtDesc(
            subscriptionId, SubscriptionTransactionStatus.APPLIED, PAYMENT_EVENTS)
        .map(latest -> latest.getId().equals(original.getId()))
        .orElse(true);
  }

  private BigDecimal refundedAmount(SubscriptionTransactionEntity original) {
    List<SubscriptionTransactionEntity> refunds =
        transactions.findByOriginalTransactionId(original.getId());
    BigDecimal total = BigDecimal.ZERO;
    for (SubscriptionTransactionEntity refund : refunds) {
      if (refund.getAmount() != null) {
        total = total.add(refund.getAmount());
      }
    }
    return total;
  }

  private static EventProcessingResult applied(UUID subscriptionId, VerifiedPaymentEvent event) {
    return new EventProcessingResult(
        EventProcessingOutcome.APPLIED, subscriptionId, event.providerEventId());
  }
}
