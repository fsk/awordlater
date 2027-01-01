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
import life.awordlater.subscription.model.RenewalRequestStatus;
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
@Table(name = "subscription_renewal_requests")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubscriptionRenewalRequestEntity extends VersionedEntity {

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "command_id", nullable = false, length = 128)
  private String commandId;

  @Column(name = "subscription_id", nullable = false)
  private UUID subscriptionId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private SubscriptionProvider provider;

  @Column(name = "provider_subscription_id", nullable = false, length = 128)
  private String providerSubscriptionId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private SubscriptionPlan plan;

  @Column(name = "expected_period_start", nullable = false)
  private Instant expectedPeriodStart;

  @Column(name = "expected_period_end", nullable = false)
  private Instant expectedPeriodEnd;

  @Column(name = "payment_attempt_id", nullable = false, length = 128)
  private String paymentAttemptId;

  @Column(name = "request_fingerprint", nullable = false, length = 64)
  private String requestFingerprint;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 32)
  private RenewalRequestStatus status;

  @Column(name = "provider_event_id", length = 128)
  private String providerEventId;

  @Column(name = "provider_transaction_id", length = 128)
  private String providerTransactionId;

  @Column(name = "occurred_at")
  private Instant occurredAt;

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

  public static SubscriptionRenewalRequestEntity accept(
      UUID ownerId,
      String commandId,
      UUID subscriptionId,
      SubscriptionProvider provider,
      String providerSubscriptionId,
      SubscriptionPlan plan,
      Instant expectedPeriodStart,
      Instant expectedPeriodEnd,
      String paymentAttemptId,
      String fingerprint,
      Instant reservedAt,
      Instant reservedUntil) {
    SubscriptionRenewalRequestEntity entity = new SubscriptionRenewalRequestEntity();
    entity.ownerId = Objects.requireNonNull(ownerId, "ownerId");
    entity.commandId = ProviderIdentifier.require(commandId, "renewal command id");
    entity.subscriptionId = Objects.requireNonNull(subscriptionId, "subscriptionId");
    entity.provider = Objects.requireNonNull(provider, "provider");
    entity.providerSubscriptionId =
        ProviderIdentifier.require(providerSubscriptionId, "provider subscription id");
    entity.plan = Objects.requireNonNull(plan, "plan");
    entity.expectedPeriodStart = Objects.requireNonNull(expectedPeriodStart, "expectedPeriodStart");
    entity.expectedPeriodEnd = Objects.requireNonNull(expectedPeriodEnd, "expectedPeriodEnd");
    entity.paymentAttemptId = ProviderIdentifier.require(paymentAttemptId, "payment attempt id");
    entity.requestFingerprint = SubscriptionEventFingerprint.requireValid(fingerprint);
    entity.status = RenewalRequestStatus.ACCEPTED;
    entity.reservedAt = Objects.requireNonNull(reservedAt, "reservedAt");
    entity.reservedUntil = Objects.requireNonNull(reservedUntil, "reservedUntil");
    entity.attemptId = UUID.randomUUID();
    return entity;
  }

  public boolean sameFingerprint(String fingerprint) {
    return requestFingerprint.equals(fingerprint);
  }

  public boolean inFlight() {
    return status == RenewalRequestStatus.ACCEPTED
        || status == RenewalRequestStatus.CHARGED
        || status == RenewalRequestStatus.RECONCILIATION_REQUIRED
        || status == RenewalRequestStatus.PROVIDER_OUTCOME_UNKNOWN;
  }

  public boolean unclaimedExpired(Instant at) {
    return status == RenewalRequestStatus.ACCEPTED
        && claimedAt == null
        && reservedUntil != null
        && !at.isBefore(reservedUntil);
  }

  public boolean authorizedCharge() {
    return claimedAt != null
        && (status == RenewalRequestStatus.ACCEPTED
            || status == RenewalRequestStatus.CHARGED
            || status == RenewalRequestStatus.COMPLETED
            || status == RenewalRequestStatus.RECONCILIATION_REQUIRED
            || (status == RenewalRequestStatus.PROVIDER_OUTCOME_UNKNOWN && hasChargedMetadata()));
  }

  public boolean matchesPeriod(Instant periodStart, Instant periodEnd) {
    return Objects.equals(expectedPeriodStart, periodStart)
        && Objects.equals(expectedPeriodEnd, periodEnd);
  }

  public PurchaseClaimResult claim(UUID attemptId, Instant at) {
    Objects.requireNonNull(attemptId, "attemptId");
    Objects.requireNonNull(at, "at");
    if (!attemptId.equals(this.attemptId) || status != RenewalRequestStatus.ACCEPTED) {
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

  public void markCharged(UUID attemptId, VerifiedPaymentEvent event) {
    Objects.requireNonNull(attemptId, "attemptId");
    Objects.requireNonNull(event, "event");
    if (!attemptId.equals(this.attemptId)) {
      throw new IllegalStateException("stale renewal attempt cannot record a charge");
    }
    if (hasChargedMetadata()
        && (status == RenewalRequestStatus.CHARGED
            || status == RenewalRequestStatus.RECONCILIATION_REQUIRED
            || status == RenewalRequestStatus.COMPLETED)) {
      return;
    }
    if (status != RenewalRequestStatus.ACCEPTED
        && status != RenewalRequestStatus.PROVIDER_OUTCOME_UNKNOWN) {
      throw new IllegalStateException("only an open renewal attempt can record a charge");
    }
    this.providerEventId = ProviderIdentifier.require(event.providerEventId(), "provider event id");
    this.providerTransactionId =
        ProviderIdentifier.require(event.providerTransactionId(), "provider transaction id");
    this.occurredAt = Objects.requireNonNull(event.occurredAt(), "occurredAt");
    this.amount = SubscriptionMoney.normalize(event.amount());
    this.currency = Objects.requireNonNull(event.currency(), "currency");
    this.status = RenewalRequestStatus.CHARGED;
  }

  public boolean hasChargedMetadata() {
    return providerEventId != null
        && providerTransactionId != null
        && occurredAt != null
        && amount != null
        && currency != null;
  }

  public VerifiedPaymentEvent chargedEvent() {
    if (!hasChargedMetadata()
        || (status != RenewalRequestStatus.CHARGED
            && status != RenewalRequestStatus.COMPLETED
            && status != RenewalRequestStatus.RECONCILIATION_REQUIRED)) {
      throw new IllegalStateException("renewal request has no charged provider event");
    }
    return new VerifiedPaymentEvent(
        provider,
        providerEventId,
        providerSubscriptionId,
        providerTransactionId,
        null,
        SubscriptionEventType.RENEWAL_SUCCEEDED,
        plan,
        occurredAt,
        expectedPeriodStart,
        expectedPeriodEnd,
        amount,
        currency);
  }

  public void markCompleted() {
    if (status == RenewalRequestStatus.COMPLETED) {
      return;
    }
    if (status != RenewalRequestStatus.CHARGED
        && status != RenewalRequestStatus.RECONCILIATION_REQUIRED) {
      throw new IllegalStateException("only a charged renewal request can complete");
    }
    this.status = RenewalRequestStatus.COMPLETED;
  }

  public void markCancelled() {
    if (status == RenewalRequestStatus.CANCELLED) {
      return;
    }
    if (status != RenewalRequestStatus.ACCEPTED || claimedAt != null) {
      throw new IllegalStateException("only an unclaimed renewal request can be cancelled");
    }
    this.status = RenewalRequestStatus.CANCELLED;
  }

  public void markFailed(UUID attemptId) {
    Objects.requireNonNull(attemptId, "attemptId");
    if (!attemptId.equals(this.attemptId)) {
      throw new IllegalStateException("stale renewal attempt cannot fail a newer reservation");
    }
    if (status == RenewalRequestStatus.FAILED) {
      return;
    }
    if (status != RenewalRequestStatus.ACCEPTED) {
      throw new IllegalStateException("confirmed renewal requests cannot become failed");
    }
    this.status = RenewalRequestStatus.FAILED;
  }

  public void markReconciliationRequired() {
    if (status == RenewalRequestStatus.RECONCILIATION_REQUIRED) {
      return;
    }
    if (status != RenewalRequestStatus.CHARGED || !hasChargedMetadata()) {
      throw new IllegalStateException("reconciliation requires a confirmed provider charge");
    }
    this.status = RenewalRequestStatus.RECONCILIATION_REQUIRED;
  }

  public void markProviderOutcomeUnknown(UUID attemptId) {
    Objects.requireNonNull(attemptId, "attemptId");
    if (!attemptId.equals(this.attemptId)) {
      throw new IllegalStateException("stale renewal attempt cannot mark an unknown outcome");
    }
    if (status == RenewalRequestStatus.PROVIDER_OUTCOME_UNKNOWN
        || status == RenewalRequestStatus.CHARGED
        || status == RenewalRequestStatus.COMPLETED
        || status == RenewalRequestStatus.RECONCILIATION_REQUIRED) {
      return;
    }
    if (status != RenewalRequestStatus.ACCEPTED || claimedAt == null || hasChargedMetadata()) {
      throw new IllegalStateException("only a claimed renewal without a charge can be unknown");
    }
    this.status = RenewalRequestStatus.PROVIDER_OUTCOME_UNKNOWN;
  }
}
