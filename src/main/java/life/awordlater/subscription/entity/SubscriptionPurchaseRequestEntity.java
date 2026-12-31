package life.awordlater.subscription.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import life.awordlater.shared.persistence.VersionedEntity;
import life.awordlater.subscription.model.ProviderIdentifier;
import life.awordlater.subscription.model.PurchaseClaimResult;
import life.awordlater.subscription.model.PurchaseRequestStatus;
import life.awordlater.subscription.model.SubscriptionEventFingerprint;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionMoney;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "subscription_purchase_requests")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubscriptionPurchaseRequestEntity extends VersionedEntity {

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "request_id", nullable = false, length = 128)
  private String requestId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private SubscriptionPlan plan;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private SubscriptionProvider provider;

  @Column(name = "request_fingerprint", nullable = false, length = 64)
  private String requestFingerprint;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 32)
  private PurchaseRequestStatus status;

  @Column(name = "subscription_id")
  private UUID subscriptionId;

  @Column(name = "provider_event_id", length = 128)
  private String providerEventId;

  @Column(name = "provider_subscription_id", length = 128)
  private String providerSubscriptionId;

  @Column(name = "provider_transaction_id", length = 128)
  private String providerTransactionId;

  @Column(name = "occurred_at")
  private Instant occurredAt;

  @Column(name = "period_start")
  private Instant periodStart;

  @Column(name = "period_end")
  private Instant periodEnd;

  @Column(precision = 19, scale = 4)
  private BigDecimal amount;

  @Column(length = 3)
  private String currency;

  @Column(name = "reserved_at", nullable = false)
  private Instant reservedAt;

  @Column(name = "reserved_until", nullable = false)
  private Instant reservedUntil;

  @Column(name = "claimed_at")
  private Instant claimedAt;

  @Column(name = "attempt_id", nullable = false)
  private UUID attemptId;

  public static SubscriptionPurchaseRequestEntity accept(
      UUID ownerId,
      String requestId,
      SubscriptionPlan plan,
      SubscriptionProvider provider,
      String fingerprint,
      Instant reservedAt,
      Instant reservedUntil) {
    SubscriptionPurchaseRequestEntity entity = new SubscriptionPurchaseRequestEntity();
    entity.ownerId = Objects.requireNonNull(ownerId, "ownerId");
    entity.requestId = ProviderIdentifier.require(requestId, "purchase request id");
    entity.plan = Objects.requireNonNull(plan, "plan");
    entity.provider = Objects.requireNonNull(provider, "provider");
    entity.requestFingerprint = SubscriptionEventFingerprint.requireValid(fingerprint);
    entity.status = PurchaseRequestStatus.ACCEPTED;
    entity.reservedAt = Objects.requireNonNull(reservedAt, "reservedAt");
    entity.reservedUntil = Objects.requireNonNull(reservedUntil, "reservedUntil");
    entity.attemptId = UUID.randomUUID();
    return entity;
  }

  public boolean sameFingerprint(String fingerprint) {
    return requestFingerprint.equals(fingerprint);
  }

  public boolean inFlight() {
    return status == PurchaseRequestStatus.ACCEPTED
        || status == PurchaseRequestStatus.CHARGED
        || status == PurchaseRequestStatus.RECONCILIATION_REQUIRED;
  }

  public boolean unclaimedExpired(Instant at) {
    return status == PurchaseRequestStatus.ACCEPTED
        && claimedAt == null
        && reservedUntil != null
        && !at.isBefore(reservedUntil);
  }

  public PurchaseClaimResult claim(UUID attemptId, Instant at) {
    Objects.requireNonNull(attemptId, "attemptId");
    Objects.requireNonNull(at, "at");
    if (!attemptId.equals(this.attemptId) || status != PurchaseRequestStatus.ACCEPTED) {
      return PurchaseClaimResult.REJECTED;
    }
    if (claimedAt == null) {
      if (!at.isBefore(reservedUntil)) {
        return PurchaseClaimResult.REJECTED;
      }
      this.claimedAt = at;
      return PurchaseClaimResult.ACQUIRED;
    }
    return PurchaseClaimResult.ALREADY_CLAIMED;
  }

  public void claim(Instant at) {
    if (claim(attemptId, at) == PurchaseClaimResult.REJECTED) {
      throw new IllegalStateException("only an accepted unexpired purchase request can be claimed");
    }
  }

  public void reopenFailed(Instant reservedAt, Instant reservedUntil) {
    if (status != PurchaseRequestStatus.FAILED) {
      throw new IllegalStateException("only a failed purchase request can be reopened");
    }
    this.reservedAt = Objects.requireNonNull(reservedAt, "reservedAt");
    this.reservedUntil = Objects.requireNonNull(reservedUntil, "reservedUntil");
    this.claimedAt = null;
    this.attemptId = UUID.randomUUID();
    this.status = PurchaseRequestStatus.ACCEPTED;
    this.subscriptionId = null;
    this.providerEventId = null;
    this.providerSubscriptionId = null;
    this.providerTransactionId = null;
    this.occurredAt = null;
    this.periodStart = null;
    this.periodEnd = null;
    this.amount = null;
    this.currency = null;
  }

  public void markCharged(VerifiedPaymentEvent event) {
    markCharged(attemptId, event);
  }

  public void markCharged(UUID attemptId, VerifiedPaymentEvent event) {
    Objects.requireNonNull(attemptId, "attemptId");
    Objects.requireNonNull(event, "event");
    if (!attemptId.equals(this.attemptId)) {
      throw new IllegalStateException("stale purchase attempt cannot record a charge");
    }
    if (status == PurchaseRequestStatus.CHARGED
        || status == PurchaseRequestStatus.RECONCILIATION_REQUIRED
        || status == PurchaseRequestStatus.COMPLETED) {
      return;
    }
    if (status != PurchaseRequestStatus.ACCEPTED) {
      throw new IllegalStateException("only an accepted purchase request can be charged");
    }
    this.providerEventId = ProviderIdentifier.require(event.providerEventId(), "provider event id");
    this.providerSubscriptionId =
        ProviderIdentifier.require(event.providerSubscriptionId(), "provider subscription id");
    this.providerTransactionId =
        ProviderIdentifier.require(event.providerTransactionId(), "provider transaction id");
    this.occurredAt = Objects.requireNonNull(event.occurredAt(), "occurredAt");
    this.periodStart = event.periodStart();
    this.periodEnd = event.periodEnd();
    this.amount = SubscriptionMoney.normalize(event.amount());
    this.currency = event.currency();
    this.status = PurchaseRequestStatus.CHARGED;
  }

  public VerifiedPaymentEvent chargedEvent() {
    if (status != PurchaseRequestStatus.CHARGED
        && status != PurchaseRequestStatus.COMPLETED
        && status != PurchaseRequestStatus.RECONCILIATION_REQUIRED) {
      throw new IllegalStateException("purchase request has no charged provider event");
    }
    SubscriptionEventType type =
        plan == SubscriptionPlan.LIFETIME
            ? SubscriptionEventType.LIFETIME_ACTIVATED
            : SubscriptionEventType.PURCHASE_SUCCEEDED;
    return new VerifiedPaymentEvent(
        provider,
        providerEventId,
        providerSubscriptionId,
        providerTransactionId,
        null,
        type,
        plan,
        occurredAt,
        periodStart,
        periodEnd,
        amount,
        currency);
  }

  public void markCompleted(UUID subscriptionId) {
    if (status == PurchaseRequestStatus.COMPLETED) {
      if (!Objects.equals(this.subscriptionId, subscriptionId)) {
        throw new IllegalStateException("completed purchase request cannot change subscription");
      }
      return;
    }
    if (status != PurchaseRequestStatus.CHARGED
        && status != PurchaseRequestStatus.RECONCILIATION_REQUIRED) {
      throw new IllegalStateException("only a charged purchase request can complete");
    }
    this.subscriptionId = Objects.requireNonNull(subscriptionId, "subscriptionId");
    this.status = PurchaseRequestStatus.COMPLETED;
  }

  public void markFailed() {
    markFailed(attemptId);
  }

  public void markFailed(UUID attemptId) {
    Objects.requireNonNull(attemptId, "attemptId");
    if (!attemptId.equals(this.attemptId)) {
      throw new IllegalStateException("stale purchase attempt cannot fail a newer reservation");
    }
    if (status == PurchaseRequestStatus.FAILED) {
      return;
    }
    if (status == PurchaseRequestStatus.COMPLETED
        || status == PurchaseRequestStatus.CHARGED
        || status == PurchaseRequestStatus.RECONCILIATION_REQUIRED) {
      throw new IllegalStateException("confirmed purchase requests cannot become failed");
    }
    this.status = PurchaseRequestStatus.FAILED;
  }

  public void markReconciliationRequired() {
    if (status == PurchaseRequestStatus.COMPLETED) {
      throw new IllegalStateException("completed purchase request cannot require reconciliation");
    }
    if (status != PurchaseRequestStatus.CHARGED
        && status != PurchaseRequestStatus.RECONCILIATION_REQUIRED) {
      throw new IllegalStateException("only a charged purchase request can require reconciliation");
    }
    this.status = PurchaseRequestStatus.RECONCILIATION_REQUIRED;
  }
}
