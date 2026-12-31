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

  @Column(name = "pending_plan_confirmed", nullable = false)
  private boolean pendingPlanConfirmed;

  @Column(name = "coverage_gap_start_at")
  private Instant coverageGapStartAt;

  @Column(name = "coverage_gap_end_at")
  private Instant coverageGapEndAt;

  @Column(name = "revoked_at")
  private Instant revokedAt;

  @Column(name = "refunded_at")
  private Instant refundedAt;

  @Column(name = "billing_anchor_at", nullable = false)
  private Instant billingAnchorAt;

  @Column(name = "current_period_start", nullable = false)
  private Instant currentPeriodStart;

  @Column(name = "replaces_subscription_id")
  private UUID replacesSubscriptionId;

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
    this.billingAnchorAt = this.startedAt;
    this.currentPeriodStart = this.startedAt;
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
      case ACTIVE -> isWithinPaidPeriod(at) && !isWithinCoverageGap(at);
      case GRACE_PERIOD ->
          (isWithinPaidPeriod(at) && !isWithinCoverageGap(at)) || isWithinGrace(at);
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

  public void renew(
      Instant periodStart, Instant periodEnd, SubscriptionPlan nextPlan, Instant evaluatedAt) {
    Objects.requireNonNull(periodStart, "periodStart");
    Objects.requireNonNull(periodEnd, "periodEnd");
    Objects.requireNonNull(nextPlan, "nextPlan");
    Objects.requireNonNull(evaluatedAt, "evaluatedAt");
    if (isLifetime() || nextPlan == SubscriptionPlan.LIFETIME) {
      throw new IllegalStateException("lifetime subscriptions cannot renew");
    }
    if (status != SubscriptionStatus.ACTIVE && status != SubscriptionStatus.GRACE_PERIOD) {
      throw new IllegalStateException("only occupying recurring subscriptions can renew");
    }
    if (!periodEnd.isAfter(periodStart)) {
      throw new IllegalArgumentException("renewed billing period must be positive");
    }
    this.currentPeriodStart = periodStart;
    if (!periodStart.isAfter(evaluatedAt) && periodStart.isAfter(this.startedAt)) {
      this.startedAt = periodStart;
    }
    this.expiresAt = periodEnd;
    this.status = SubscriptionStatus.ACTIVE;
    this.gracePeriodUntil = null;
    clearCoverageGap();
    if (nextPlan != this.plan && evaluatedAt.isBefore(periodStart)) {
      this.pendingPlan = nextPlan;
      this.pendingPlanEffectiveAt = periodStart;
      this.pendingPlanConfirmed = true;
      return;
    }
    this.plan = nextPlan;
    clearPendingPlan();
  }

  public void alignPaidCoverage(
      SubscriptionPlan plan,
      Instant startedAt,
      Instant expiresAt,
      Instant currentPeriodStart,
      SubscriptionPlan pendingPlan,
      Instant pendingPlanEffectiveAt,
      boolean pendingPlanConfirmed,
      Instant coverageGapStartAt,
      Instant coverageGapEndAt) {
    Objects.requireNonNull(plan, "plan");
    Objects.requireNonNull(startedAt, "startedAt");
    Objects.requireNonNull(currentPeriodStart, "currentPeriodStart");
    if (status != SubscriptionStatus.ACTIVE
        && status != SubscriptionStatus.GRACE_PERIOD
        && status != SubscriptionStatus.REFUNDED) {
      throw new IllegalStateException(
          "only occupying or refunded subscriptions can realign coverage");
    }
    this.plan = plan;
    this.startedAt = startedAt;
    this.expiresAt = expiresAt;
    this.currentPeriodStart = currentPeriodStart;
    this.status = SubscriptionStatus.ACTIVE;
    this.gracePeriodUntil = null;
    this.refundedAt = null;
    if (pendingPlan == null) {
      clearPendingPlan();
      replaceCoverageGap(coverageGapStartAt, coverageGapEndAt);
      return;
    }
    this.pendingPlan = pendingPlan;
    this.pendingPlanEffectiveAt =
        Objects.requireNonNull(pendingPlanEffectiveAt, "pendingPlanEffectiveAt");
    this.pendingPlanConfirmed = pendingPlanConfirmed;
    replaceCoverageGap(coverageGapStartAt, coverageGapEndAt);
  }

  public SubscriptionPlan effectivePlanAt(Instant at) {
    Objects.requireNonNull(at, "at");
    if (pendingPlan != null
        && pendingPlanEffectiveAt != null
        && !at.isBefore(pendingPlanEffectiveAt)
        && expiresAt != null
        && expiresAt.isAfter(pendingPlanEffectiveAt)) {
      return pendingPlan;
    }
    return plan;
  }

  public void linkReplacement(UUID replacedSubscriptionId) {
    Objects.requireNonNull(replacedSubscriptionId, "replacedSubscriptionId");
    if (!isLifetime()) {
      throw new IllegalStateException("only lifetime subscriptions can replace another grant");
    }
    if (getId() != null && getId().equals(replacedSubscriptionId)) {
      throw new IllegalArgumentException("a subscription cannot replace itself");
    }
    if (this.replacesSubscriptionId != null
        && !this.replacesSubscriptionId.equals(replacedSubscriptionId)) {
      throw new IllegalStateException("replacement link is immutable");
    }
    this.replacesSubscriptionId = replacedSubscriptionId;
  }

  public void restoreAfterLifetimeRefund(Instant at) {
    Objects.requireNonNull(at, "at");
    if (isLifetime()) {
      throw new IllegalStateException("lifetime subscriptions cannot be restored");
    }
    if (status != SubscriptionStatus.SUPERSEDED) {
      throw new IllegalStateException("only a superseded recurring subscription can be restored");
    }
    if (expiresAt == null || !at.isBefore(expiresAt) || at.isBefore(startedAt)) {
      throw new IllegalStateException("expired paid periods cannot be restored");
    }
    this.status = SubscriptionStatus.ACTIVE;
    this.autoRenewEnabled = false;
    this.gracePeriodUntil = null;
    clearPendingPlan();
  }

  public void revokeIncludingSuperseded(Instant revokedAt) {
    Objects.requireNonNull(revokedAt, "revokedAt");
    if (status == SubscriptionStatus.REVOKED) {
      return;
    }
    if (status != SubscriptionStatus.SUPERSEDED && !occupiesEntitlementSlot()) {
      throw new IllegalStateException("subscription cannot be revoked from its current status");
    }
    this.status = SubscriptionStatus.REVOKED;
    this.revokedAt = revokedAt;
    this.autoRenewEnabled = false;
    clearPendingPlan();
  }

  public void refundIncludingSuperseded(Instant refundedAt) {
    Objects.requireNonNull(refundedAt, "refundedAt");
    if (status == SubscriptionStatus.REFUNDED) {
      return;
    }
    if (status != SubscriptionStatus.SUPERSEDED && !occupiesEntitlementSlot()) {
      throw new IllegalStateException("subscription cannot be refunded from its current status");
    }
    this.status = SubscriptionStatus.REFUNDED;
    this.refundedAt = refundedAt;
    this.autoRenewEnabled = false;
    clearPendingPlan();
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
    this.pendingPlanConfirmed = false;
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

  private boolean isWithinCoverageGap(Instant at) {
    return coverageGapStartAt != null
        && coverageGapEndAt != null
        && !at.isBefore(coverageGapStartAt)
        && at.isBefore(coverageGapEndAt);
  }

  private void replaceCoverageGap(Instant gapStart, Instant gapEnd) {
    if (gapStart == null && gapEnd == null) {
      clearCoverageGap();
      return;
    }
    this.coverageGapStartAt = Objects.requireNonNull(gapStart, "coverageGapStartAt");
    this.coverageGapEndAt = Objects.requireNonNull(gapEnd, "coverageGapEndAt");
  }

  private void clearCoverageGap() {
    this.coverageGapStartAt = null;
    this.coverageGapEndAt = null;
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

  public void clearPendingPlanChange() {
    clearPendingPlan();
  }

  private void clearPendingPlan() {
    this.pendingPlan = null;
    this.pendingPlanEffectiveAt = null;
    this.pendingPlanConfirmed = false;
  }

  private static UUID requireOwner(UUID ownerId) {
    return Objects.requireNonNull(ownerId, "ownerId");
  }
}
