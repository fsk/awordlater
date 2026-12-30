package life.awordlater.subscription.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import life.awordlater.shared.persistence.VersionedEntity;
import life.awordlater.subscription.model.ProviderIdentifier;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionStatus;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "subscriptions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubscriptionEntity extends VersionedEntity {

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private SubscriptionPlan plan;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private SubscriptionStatus status;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private SubscriptionProvider provider;

  @Column(name = "provider_subscription_id", length = 128)
  private String providerSubscriptionId;

  @Column(name = "started_at", nullable = false)
  private Instant startedAt;

  @Column(name = "expires_at")
  private Instant expiresAt;

  @Column(name = "auto_renew_enabled", nullable = false)
  private boolean autoRenewEnabled;

  @Column(name = "cancelled_at")
  private Instant cancelledAt;

  @Column(name = "grace_period_until")
  private Instant gracePeriodUntil;

  @Enumerated(EnumType.STRING)
  @Column(name = "pending_plan", length = 16)
  private SubscriptionPlan pendingPlan;

  @Column(name = "pending_plan_effective_at")
  private Instant pendingPlanEffectiveAt;

  @Column(name = "revoked_at")
  private Instant revokedAt;

  @Column(name = "refunded_at")
  private Instant refundedAt;

  @Builder
  private SubscriptionEntity(
      UUID ownerId,
      SubscriptionPlan plan,
      SubscriptionStatus status,
      SubscriptionProvider provider,
      String providerSubscriptionId,
      Instant startedAt,
      Instant expiresAt,
      boolean autoRenewEnabled) {
    this.ownerId = requireOwner(ownerId);
    this.plan = Objects.requireNonNull(plan, "plan");
    this.status = status == null ? SubscriptionStatus.ACTIVE : status;
    this.provider = Objects.requireNonNull(provider, "provider");
    this.providerSubscriptionId =
        ProviderIdentifier.optional(providerSubscriptionId, "provider subscription id");
    this.startedAt = Objects.requireNonNull(startedAt, "startedAt");
    this.expiresAt = expiresAt;
    this.autoRenewEnabled = autoRenewEnabled;
    validateNewState();
  }

  public static SubscriptionEntity monthly(
      UUID ownerId,
      SubscriptionProvider provider,
      String providerSubscriptionId,
      Instant startedAt,
      Instant expiresAt) {
    return builder()
        .ownerId(ownerId)
        .plan(SubscriptionPlan.MONTHLY)
        .status(SubscriptionStatus.ACTIVE)
        .provider(provider)
        .providerSubscriptionId(providerSubscriptionId)
        .startedAt(startedAt)
        .expiresAt(expiresAt)
        .autoRenewEnabled(true)
        .build();
  }

  public static SubscriptionEntity yearly(
      UUID ownerId,
      SubscriptionProvider provider,
      String providerSubscriptionId,
      Instant startedAt,
      Instant expiresAt) {
    return builder()
        .ownerId(ownerId)
        .plan(SubscriptionPlan.YEARLY)
        .status(SubscriptionStatus.ACTIVE)
        .provider(provider)
        .providerSubscriptionId(providerSubscriptionId)
        .startedAt(startedAt)
        .expiresAt(expiresAt)
        .autoRenewEnabled(true)
        .build();
  }

  public static SubscriptionEntity lifetime(
      UUID ownerId,
      SubscriptionProvider provider,
      String providerSubscriptionId,
      Instant startedAt) {
    return builder()
        .ownerId(ownerId)
        .plan(SubscriptionPlan.LIFETIME)
        .status(SubscriptionStatus.ACTIVE)
        .provider(provider)
        .providerSubscriptionId(providerSubscriptionId)
        .startedAt(startedAt)
        .expiresAt(null)
        .autoRenewEnabled(false)
        .build();
  }

  public boolean isLifetime() {
    return plan == SubscriptionPlan.LIFETIME;
  }

  public boolean occupiesEntitlementSlot() {
    return status == SubscriptionStatus.ACTIVE || status == SubscriptionStatus.GRACE_PERIOD;
  }

  public boolean grantsPremiumAt(Instant at) {
    Objects.requireNonNull(at, "at");
    return switch (status) {
      case ACTIVE -> isWithinPaidPeriod(at);
      case GRACE_PERIOD -> isWithinPaidPeriod(at) || isWithinGrace(at);
      case PENDING, EXPIRED, REVOKED, REFUNDED, SUPERSEDED -> false;
    };
  }

  public boolean isExpiredAt(Instant at) {
    Objects.requireNonNull(at, "at");
    if (!occupiesEntitlementSlot() || isLifetime()) {
      return false;
    }
    if (status == SubscriptionStatus.GRACE_PERIOD) {
      return gracePeriodUntil != null && !at.isBefore(gracePeriodUntil);
    }
    return expiresAt != null && !at.isBefore(expiresAt);
  }

  public void expire(Instant at) {
    Objects.requireNonNull(at, "at");
    if (isLifetime()) {
      throw new IllegalStateException("lifetime subscriptions cannot expire");
    }
    if (!isExpiredAt(at) && occupiesEntitlementSlot()) {
      throw new IllegalStateException("subscription is still within its validity window");
    }
    if (!occupiesEntitlementSlot() && status != SubscriptionStatus.PENDING) {
      throw new IllegalStateException("only occupying or pending subscriptions can expire");
    }
    this.status = SubscriptionStatus.EXPIRED;
    this.autoRenewEnabled = false;
    clearPendingPlan();
  }

  public void markSuperseded() {
    if (isLifetime()) {
      throw new IllegalStateException("lifetime subscriptions cannot be superseded");
    }
    if (status != SubscriptionStatus.ACTIVE && status != SubscriptionStatus.GRACE_PERIOD) {
      throw new IllegalStateException("only occupying recurring subscriptions can be superseded");
    }
    this.status = SubscriptionStatus.SUPERSEDED;
    this.autoRenewEnabled = false;
    clearPendingPlan();
  }

  public void enterGracePeriod(Instant gracePeriodUntil) {
    Objects.requireNonNull(gracePeriodUntil, "gracePeriodUntil");
    if (isLifetime()) {
      throw new IllegalStateException("lifetime subscriptions cannot enter grace");
    }
    if (status == SubscriptionStatus.GRACE_PERIOD) {
      if (!gracePeriodUntil.equals(this.gracePeriodUntil)) {
        throw new IllegalStateException(
            "repeated failures must not extend the original grace deadline");
      }
      return;
    }
    if (status != SubscriptionStatus.ACTIVE) {
      throw new IllegalStateException("only active recurring subscriptions can enter grace");
    }
    if (!autoRenewEnabled) {
      throw new IllegalStateException("voluntary non-renewal does not start grace");
    }
    if (expiresAt == null || !gracePeriodUntil.isAfter(expiresAt)) {
      throw new IllegalArgumentException("grace deadline must be after the paid period end");
    }
    this.status = SubscriptionStatus.GRACE_PERIOD;
    this.gracePeriodUntil = gracePeriodUntil;
  }

  public void disableAutoRenewal(Instant cancelledAt) {
    Objects.requireNonNull(cancelledAt, "cancelledAt");
    if (isLifetime()) {
      throw new IllegalStateException("lifetime subscriptions do not renew");
    }
    if (status != SubscriptionStatus.ACTIVE && status != SubscriptionStatus.GRACE_PERIOD) {
      throw new IllegalStateException("auto-renewal can be disabled only while occupying");
    }
    this.autoRenewEnabled = false;
    this.cancelledAt = cancelledAt;
  }

  public void restoreAutoRenewal() {
    if (isLifetime()) {
      throw new IllegalStateException("lifetime subscriptions do not renew");
    }
    if (status != SubscriptionStatus.ACTIVE) {
      throw new IllegalStateException("cancellation reversal requires an active paid period");
    }
    this.autoRenewEnabled = true;
    this.cancelledAt = null;
  }

  public void schedulePlanChange(SubscriptionPlan pendingPlan, Instant effectiveAt) {
    Objects.requireNonNull(pendingPlan, "pendingPlan");
    Objects.requireNonNull(effectiveAt, "effectiveAt");
    if (isLifetime() || pendingPlan == SubscriptionPlan.LIFETIME) {
      throw new IllegalStateException("lifetime cannot be a scheduled recurring transition");
    }
    if (status != SubscriptionStatus.ACTIVE && status != SubscriptionStatus.GRACE_PERIOD) {
      throw new IllegalStateException("plan changes can be scheduled only while occupying");
    }
    if (pendingPlan == plan) {
      throw new IllegalArgumentException("pending plan cannot equal the current plan");
    }
    if (expiresAt == null || !effectiveAt.equals(expiresAt)) {
      throw new IllegalArgumentException("pending plan must apply at the current billing boundary");
    }
    this.pendingPlan = pendingPlan;
    this.pendingPlanEffectiveAt = effectiveAt;
  }

  public void revoke(Instant revokedAt) {
    Objects.requireNonNull(revokedAt, "revokedAt");
    requireOccupying();
    this.status = SubscriptionStatus.REVOKED;
    this.revokedAt = revokedAt;
    this.autoRenewEnabled = false;
    clearPendingPlan();
  }

  public void refund(Instant refundedAt) {
    Objects.requireNonNull(refundedAt, "refundedAt");
    requireOccupying();
    this.status = SubscriptionStatus.REFUNDED;
    this.refundedAt = refundedAt;
    this.autoRenewEnabled = false;
    clearPendingPlan();
  }

  private boolean isWithinPaidPeriod(Instant at) {
    return !at.isBefore(startedAt) && (expiresAt == null || at.isBefore(expiresAt));
  }

  private boolean isWithinGrace(Instant at) {
    return status == SubscriptionStatus.GRACE_PERIOD
        && expiresAt != null
        && gracePeriodUntil != null
        && !at.isBefore(expiresAt)
        && at.isBefore(gracePeriodUntil);
  }

  private void validateNewState() {
    if (status != SubscriptionStatus.PENDING && status != SubscriptionStatus.ACTIVE) {
      throw new IllegalArgumentException("new subscriptions must start as PENDING or ACTIVE");
    }
    if (isLifetime()) {
      if (status == SubscriptionStatus.PENDING) {
        throw new IllegalArgumentException("pending lifetime purchases are not persisted");
      }
      if (expiresAt != null) {
        throw new IllegalArgumentException("lifetime subscriptions cannot expire");
      }
      if (autoRenewEnabled) {
        throw new IllegalArgumentException("lifetime subscriptions cannot renew automatically");
      }
    } else if (expiresAt == null || !expiresAt.isAfter(startedAt)) {
      throw new IllegalArgumentException("recurring subscriptions require a valid billing period");
    }
  }

  private void requireOccupying() {
    if (!occupiesEntitlementSlot()) {
      throw new IllegalStateException("subscription is not occupying an entitlement slot");
    }
  }

  private void clearPendingPlan() {
    this.pendingPlan = null;
    this.pendingPlanEffectiveAt = null;
  }

  private static UUID requireOwner(UUID ownerId) {
    return Objects.requireNonNull(ownerId, "ownerId");
  }
}
