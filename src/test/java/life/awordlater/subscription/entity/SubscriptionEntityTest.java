package life.awordlater.subscription.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionStatus;
import org.junit.jupiter.api.Test;

class SubscriptionEntityTest {

  private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final Instant START = Instant.parse("2026-01-01T12:00:00Z");
  private static final Instant MONTH_END = Instant.parse("2026-02-01T12:00:00Z");
  private static final Instant YEAR_END = Instant.parse("2027-01-01T12:00:00Z");
  private static final Instant GRACE_END = Instant.parse("2026-02-04T12:00:00Z");

  @Test
  void createsValidMonthlyYearlyAndLifetimeSubscriptions() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    SubscriptionEntity yearly =
        SubscriptionEntity.yearly(OWNER, SubscriptionProvider.MOCK, "sub-y", START, YEAR_END);
    SubscriptionEntity lifetime =
        SubscriptionEntity.lifetime(OWNER, SubscriptionProvider.MOCK, "sub-l", START);

    assertThat(monthly.getOwnerId()).isEqualTo(OWNER);
    assertThat(monthly.getProviderSubscriptionId()).isEqualTo("sub-m");
    assertThat(monthly.getPlan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(monthly.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(monthly.isAutoRenewEnabled()).isTrue();
    assertThat(yearly.getExpiresAt()).isEqualTo(YEAR_END);
    assertThat(lifetime.isLifetime()).isTrue();
    assertThat(lifetime.getExpiresAt()).isNull();
    assertThat(lifetime.isAutoRenewEnabled()).isFalse();
    assertThat(monthly.getId()).isNull();
    assertThat(monthly.getVersion()).isNull();
  }

  @Test
  void rejectsInvalidRecurringPeriodAndLifetimeInvariants() {
    assertThatThrownBy(
            () ->
                SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, START))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                SubscriptionEntity.builder()
                    .ownerId(OWNER)
                    .plan(SubscriptionPlan.LIFETIME)
                    .provider(SubscriptionProvider.MOCK)
                    .startedAt(START)
                    .expiresAt(MONTH_END)
                    .autoRenewEnabled(false)
                    .build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                SubscriptionEntity.builder()
                    .ownerId(OWNER)
                    .plan(SubscriptionPlan.LIFETIME)
                    .provider(SubscriptionProvider.MOCK)
                    .startedAt(START)
                    .autoRenewEnabled(true)
                    .build())
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void expiresOccupyingSubscriptionOnlyAfterValidityEnds() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);

    assertThat(monthly.isExpiredAt(MONTH_END.minusSeconds(1))).isFalse();
    assertThat(monthly.isExpiredAt(MONTH_END)).isTrue();
    assertThatThrownBy(() -> monthly.expire(MONTH_END.minusSeconds(1)))
        .isInstanceOf(IllegalStateException.class);

    monthly.schedulePlanChange(SubscriptionPlan.YEARLY, MONTH_END, START);
    monthly.expire(MONTH_END);
    assertThat(monthly.getStatus()).isEqualTo(SubscriptionStatus.EXPIRED);
    assertThat(monthly.occupiesEntitlementSlot()).isFalse();
    assertThat(monthly.getExpiresAt()).isEqualTo(MONTH_END);
    assertThat(monthly.getPendingPlan()).isNull();
    assertThat(monthly.isExpiredAt(MONTH_END.plusSeconds(1))).isFalse();
  }

  @Test
  void gracePeriodUsesExclusiveDeadlineAndDoesNotExtend() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    assertThatThrownBy(() -> monthly.enterGracePeriod(MONTH_END))
        .isInstanceOf(IllegalArgumentException.class);
    monthly.enterGracePeriod(GRACE_END);

    assertThat(monthly.grantsGraceAt(MONTH_END)).isTrue();
    assertThat(monthly.grantsGraceAt(GRACE_END.minusSeconds(1))).isTrue();
    assertThat(monthly.grantsGraceAt(GRACE_END)).isFalse();
    monthly.enterGracePeriod(GRACE_END);
    assertThatThrownBy(() -> monthly.enterGracePeriod(GRACE_END.plusSeconds(1)))
        .isInstanceOf(IllegalStateException.class);

    assertThat(monthly.isExpiredAt(GRACE_END.minusSeconds(1))).isFalse();
    assertThat(monthly.isExpiredAt(GRACE_END)).isTrue();
    monthly.expire(GRACE_END);
    assertThat(monthly.getStatus()).isEqualTo(SubscriptionStatus.EXPIRED);
    assertThat(monthly.getGracePeriodUntil()).isEqualTo(GRACE_END);
  }

  @Test
  void lifetimeCannotEnterGraceAndVoluntaryCancelDoesNotStartGrace() {
    SubscriptionEntity lifetime =
        SubscriptionEntity.lifetime(OWNER, SubscriptionProvider.MOCK, "sub-l", START);
    assertThatThrownBy(() -> lifetime.enterGracePeriod(GRACE_END))
        .isInstanceOf(IllegalStateException.class);

    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    monthly.disableAutoRenewal(START.plusSeconds(60));
    assertThatThrownBy(() -> monthly.enterGracePeriod(GRACE_END))
        .isInstanceOf(IllegalStateException.class);
    monthly.restoreAutoRenewal();
    assertThat(monthly.isAutoRenewEnabled()).isTrue();
  }

  @Test
  void schedulesOnlyOppositeRecurringPlanAtBillingBoundary() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    monthly.schedulePlanChange(SubscriptionPlan.YEARLY, MONTH_END, START);
    assertThat(monthly.getPendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);

    assertThatThrownBy(() -> monthly.schedulePlanChange(SubscriptionPlan.MONTHLY, MONTH_END, START))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> monthly.schedulePlanChange(SubscriptionPlan.YEARLY, START, START))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> monthly.schedulePlanChange(SubscriptionPlan.LIFETIME, MONTH_END, START))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void supersedePreservesBillingTimestampsAndClearsPendingChange() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    monthly.schedulePlanChange(SubscriptionPlan.YEARLY, MONTH_END, START);
    monthly.markSuperseded();

    assertThat(monthly.getStatus()).isEqualTo(SubscriptionStatus.SUPERSEDED);
    assertThat(monthly.getStartedAt()).isEqualTo(START);
    assertThat(monthly.getExpiresAt()).isEqualTo(MONTH_END);
    assertThat(monthly.isAutoRenewEnabled()).isFalse();
    assertThat(monthly.getPendingPlan()).isNull();
    assertThat(monthly.occupiesEntitlementSlot()).isFalse();
    assertThatThrownBy(monthly::markSuperseded).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void terminalTransitionsRejectFurtherMutation() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    monthly.schedulePlanChange(SubscriptionPlan.YEARLY, MONTH_END, START);
    monthly.revoke(START.plusSeconds(10));
    assertThat(monthly.getStatus()).isEqualTo(SubscriptionStatus.REVOKED);
    assertThat(monthly.getPendingPlan()).isNull();
    assertThatThrownBy(() -> monthly.refund(START.plusSeconds(11)))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> monthly.revoke(START.plusSeconds(12)))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> monthly.disableAutoRenewal(START.plusSeconds(13)))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> monthly.schedulePlanChange(SubscriptionPlan.YEARLY, MONTH_END, START))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void builderCannotAssignTechnicalFieldsAndEntityHasNoPublicSetters() {
    assertThat(
            Arrays.stream(SubscriptionEntity.SubscriptionEntityBuilder.class.getMethods())
                .map(Method::getName))
        .doesNotContain("id", "createdAt", "updatedAt", "version", "statusAfterBuild");
    assertThat(
            Arrays.stream(SubscriptionEntity.class.getMethods())
                .map(Method::getName)
                .filter(name -> name.startsWith("set")))
        .isEmpty();
  }

  @Test
  void pendingDoesNotOccupySlotAndPaidPeriodIsHalfOpen() {
    SubscriptionEntity pending =
        SubscriptionEntity.builder()
            .ownerId(OWNER)
            .plan(SubscriptionPlan.MONTHLY)
            .status(SubscriptionStatus.PENDING)
            .provider(SubscriptionProvider.MOCK)
            .startedAt(START)
            .expiresAt(MONTH_END)
            .autoRenewEnabled(true)
            .build();
    assertThat(pending.occupiesEntitlementSlot()).isFalse();
    pending.expire(START);
    assertThat(pending.getStatus()).isEqualTo(SubscriptionStatus.EXPIRED);

    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    assertThat(monthly.occupiesEntitlementSlot()).isTrue();
    assertThat(monthly.isExpiredAt(START)).isFalse();
    assertThat(monthly.isExpiredAt(MONTH_END)).isTrue();
    monthly.schedulePlanChange(SubscriptionPlan.YEARLY, MONTH_END, START);
    monthly.refund(START.plusSeconds(3));
    assertThat(monthly.getStatus()).isEqualTo(SubscriptionStatus.REFUNDED);
    assertThat(monthly.getPendingPlan()).isNull();

    SubscriptionEntity lifetime =
        SubscriptionEntity.lifetime(OWNER, SubscriptionProvider.MOCK, "sub-l", START);
    assertThat(lifetime.isExpiredAt(START.plusSeconds(1))).isFalse();
    SubscriptionEntity preserved =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "Sub-Trim", START, MONTH_END);
    assertThat(preserved.getProviderSubscriptionId()).isEqualTo("Sub-Trim");
    SubscriptionEntity withoutProviderId =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, null, START, MONTH_END);
    assertThat(withoutProviderId.getProviderSubscriptionId()).isNull();
    assertThatThrownBy(
            () ->
                SubscriptionEntity.monthly(
                    OWNER, SubscriptionProvider.MOCK, "  sub-trim  ", START, MONTH_END))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void occupyingLifecycleWindowsStayIndependentOfPaidCoverage() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    assertThat(monthly.occupiesEntitlementSlot()).isTrue();
    assertThat(monthly.isExpiredAt(START.minusNanos(1_000))).isFalse();
    assertThat(monthly.isExpiredAt(START)).isFalse();
    assertThat(monthly.isExpiredAt(MONTH_END.minusNanos(1_000))).isFalse();
    assertThat(monthly.isExpiredAt(MONTH_END)).isTrue();
    monthly.disableAutoRenewal(START.plusSeconds(5));
    assertThat(monthly.occupiesEntitlementSlot()).isTrue();
    monthly.restoreAutoRenewal();

    monthly.enterGracePeriod(GRACE_END);
    assertThat(monthly.grantsGraceAt(MONTH_END)).isTrue();
    assertThat(monthly.grantsGraceAt(GRACE_END.minusNanos(1_000))).isTrue();
    assertThat(monthly.grantsGraceAt(GRACE_END)).isFalse();
    assertThat(monthly.isExpiredAt(GRACE_END.minusNanos(1_000))).isFalse();
    assertThat(monthly.isExpiredAt(GRACE_END)).isTrue();

    SubscriptionEntity lifetime =
        SubscriptionEntity.lifetime(OWNER, SubscriptionProvider.MOCK, "sub-l", START);
    assertThat(lifetime.occupiesEntitlementSlot()).isTrue();
    assertThat(lifetime.isExpiredAt(START.plusSeconds(86_400L * 3650))).isFalse();
    assertThatThrownBy(() -> lifetime.expire(START.plusSeconds(1)))
        .isInstanceOf(IllegalStateException.class);
    lifetime.refund(START.plusSeconds(2));
    assertThat(lifetime.occupiesEntitlementSlot()).isFalse();

    SubscriptionEntity revoked =
        SubscriptionEntity.lifetime(OWNER, SubscriptionProvider.MOCK, "sub-r", START);
    revoked.revoke(START.plusSeconds(4));
    assertThat(revoked.occupiesEntitlementSlot()).isFalse();
  }

  @Test
  void pendingLifetimeIsRejectedAndTerminalStatusesNeverGrantPremium() {
    assertThatThrownBy(
            () ->
                SubscriptionEntity.builder()
                    .ownerId(OWNER)
                    .plan(SubscriptionPlan.LIFETIME)
                    .status(SubscriptionStatus.PENDING)
                    .provider(SubscriptionProvider.MOCK)
                    .startedAt(START)
                    .autoRenewEnabled(false)
                    .build())
        .isInstanceOf(IllegalArgumentException.class);

    SubscriptionEntity pending =
        SubscriptionEntity.builder()
            .ownerId(OWNER)
            .plan(SubscriptionPlan.MONTHLY)
            .status(SubscriptionStatus.PENDING)
            .provider(SubscriptionProvider.MOCK)
            .startedAt(START)
            .expiresAt(MONTH_END)
            .autoRenewEnabled(true)
            .build();
    assertThat(pending.occupiesEntitlementSlot()).isFalse();

    SubscriptionEntity expired =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-e", START, MONTH_END);
    expired.expire(MONTH_END);
    assertThat(expired.occupiesEntitlementSlot()).isFalse();
    assertThat(expired.isAutoRenewEnabled()).isFalse();

    SubscriptionEntity superseded =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-s", START, MONTH_END);
    superseded.markSuperseded();
    assertThat(superseded.occupiesEntitlementSlot()).isFalse();
    assertThat(superseded.isAutoRenewEnabled()).isFalse();
  }

  @Test
  void rejectsMissingOwnerAndBlankProviderSubscriptionId() {
    assertThatThrownBy(
            () ->
                SubscriptionEntity.monthly(
                    null, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () ->
                SubscriptionEntity.monthly(
                    OWNER, SubscriptionProvider.MOCK, "  ", START, MONTH_END))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void earlyRenewalPreservesEntitlementStartAndDelaysPlanChange() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    Instant early = MONTH_END.minusSeconds(2 * 24 * 60 * 60);
    monthly.schedulePlanChange(SubscriptionPlan.YEARLY, MONTH_END, START);
    monthly.renew(MONTH_END, Instant.parse("2027-02-01T12:00:00Z"), SubscriptionPlan.YEARLY, early);

    assertThat(monthly.getStartedAt()).isEqualTo(START);
    assertThat(monthly.getPlan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(monthly.getPendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);
    assertThat(monthly.occupiesEntitlementSlot()).isTrue();
    assertThat(monthly.isExpiredAt(early)).isFalse();
    assertThat(monthly.effectivePlanAt(MONTH_END.minusNanos(1_000)))
        .isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(monthly.effectivePlanAt(MONTH_END)).isEqualTo(SubscriptionPlan.YEARLY);
    monthly.applyConfirmedPlanIfDue(MONTH_END);
    assertThat(monthly.getPlan()).isEqualTo(SubscriptionPlan.YEARLY);
    assertThat(monthly.getPendingPlan()).isNull();
    monthly.schedulePlanChange(
        SubscriptionPlan.MONTHLY, Instant.parse("2027-02-01T12:00:00Z"), MONTH_END);
    assertThat(monthly.getPendingPlan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(monthly.effectivePlanAt(MONTH_END)).isEqualTo(SubscriptionPlan.YEARLY);
  }

  @Test
  void renewsRestoresAndRejectsInvalidReplacementLinks() throws Exception {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    monthly.enterGracePeriod(GRACE_END);
    monthly.schedulePlanChange(SubscriptionPlan.YEARLY, MONTH_END, START);
    monthly.renew(
        MONTH_END, Instant.parse("2026-03-01T12:00:00Z"), SubscriptionPlan.YEARLY, MONTH_END);
    assertThat(monthly.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(monthly.getPlan()).isEqualTo(SubscriptionPlan.YEARLY);
    assertThat(monthly.getStartedAt()).isEqualTo(MONTH_END);
    assertThat(monthly.getGracePeriodUntil()).isNull();
    assertThat(monthly.getPendingPlan()).isNull();
    assertThat(monthly.getBillingAnchorAt()).isEqualTo(START);

    monthly.schedulePlanChange(
        SubscriptionPlan.MONTHLY, Instant.parse("2026-03-01T12:00:00Z"), MONTH_END);
    monthly.markSuperseded();
    Field pendingPlan = SubscriptionEntity.class.getDeclaredField("pendingPlan");
    pendingPlan.setAccessible(true);
    pendingPlan.set(monthly, SubscriptionPlan.MONTHLY);
    Field pendingPlanEffectiveAt =
        SubscriptionEntity.class.getDeclaredField("pendingPlanEffectiveAt");
    pendingPlanEffectiveAt.setAccessible(true);
    pendingPlanEffectiveAt.set(monthly, Instant.parse("2026-03-01T12:00:00Z"));
    monthly.restoreAfterLifetimeRefund(MONTH_END.plusSeconds(10));
    assertThat(monthly.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(monthly.isAutoRenewEnabled()).isFalse();
    assertThat(monthly.getPendingPlan()).isNull();
    assertThat(monthly.getPendingPlanEffectiveAt()).isNull();
    assertThat(monthly.getExpiresAt()).isEqualTo(Instant.parse("2026-03-01T12:00:00Z"));
    assertThat(monthly.getGracePeriodUntil()).isNull();

    SubscriptionEntity lifetime =
        SubscriptionEntity.lifetime(OWNER, SubscriptionProvider.MOCK, "sub-l", START);
    UUID replaced = UUID.fromString("22222222-2222-2222-2222-222222222222");
    lifetime.linkReplacement(replaced);
    assertThat(lifetime.getReplacesSubscriptionId()).isEqualTo(replaced);
    Field id = life.awordlater.shared.persistence.BaseEntity.class.getDeclaredField("id");
    id.setAccessible(true);
    id.set(lifetime, replaced);
    assertThatThrownBy(() -> lifetime.linkReplacement(replaced))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> monthly.linkReplacement(replaced))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> lifetime.restoreAfterLifetimeRefund(START))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () -> lifetime.linkReplacement(UUID.fromString("33333333-3333-3333-3333-333333333333")))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void refundsAndRevokesOccupyingAndSupersededGrants() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    monthly.schedulePlanChange(SubscriptionPlan.YEARLY, MONTH_END, START);
    monthly.clearPendingPlanChange();
    assertThat(monthly.getPendingPlan()).isNull();
    monthly.schedulePlanChange(SubscriptionPlan.YEARLY, MONTH_END, START);

    monthly.refundIncludingSuperseded(START.plusSeconds(10));
    assertThat(monthly.getStatus()).isEqualTo(SubscriptionStatus.REFUNDED);
    assertThat(monthly.getPendingPlan()).isNull();
    monthly.refundIncludingSuperseded(START.plusSeconds(20));
    assertThat(monthly.getRefundedAt()).isEqualTo(START.plusSeconds(10));

    SubscriptionEntity yearly =
        SubscriptionEntity.yearly(OWNER, SubscriptionProvider.MOCK, "sub-y", START, YEAR_END);
    yearly.schedulePlanChange(SubscriptionPlan.MONTHLY, YEAR_END, START);
    yearly.revokeIncludingSuperseded(START.plusSeconds(30));
    assertThat(yearly.getStatus()).isEqualTo(SubscriptionStatus.REVOKED);
    assertThat(yearly.getPendingPlan()).isNull();
    SubscriptionEntity superseded =
        SubscriptionEntity.yearly(OWNER, SubscriptionProvider.MOCK, "sub-s", START, YEAR_END);
    superseded.markSuperseded();
    superseded.revokeIncludingSuperseded(START.plusSeconds(35));
    assertThat(superseded.getStatus()).isEqualTo(SubscriptionStatus.REVOKED);
    yearly.revokeIncludingSuperseded(START.plusSeconds(40));
    assertThat(yearly.getRevokedAt()).isEqualTo(START.plusSeconds(30));

    SubscriptionEntity expired =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-e", START, MONTH_END);
    expired.expire(MONTH_END);
    assertThatThrownBy(() -> expired.refundIncludingSuperseded(MONTH_END))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> expired.revokeIncludingSuperseded(MONTH_END))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () ->
                SubscriptionEntity.monthly(
                        OWNER, SubscriptionProvider.MOCK, "sub-r", START, MONTH_END)
                    .renew(MONTH_END, START, SubscriptionPlan.MONTHLY, MONTH_END))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void paidCoverageRealignmentKeepsGapsAndConfirmedPendingPlans() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-gap", START, MONTH_END);
    Instant march = Instant.parse("2026-03-01T12:00:00Z");
    Instant april = Instant.parse("2026-04-01T12:00:00Z");
    monthly.alignPaidCoverage(SubscriptionPlan.MONTHLY, START, april, START, null, null, false);
    assertThat(monthly.getExpiresAt()).isEqualTo(april);
    assertThat(monthly.getStatus())
        .isEqualTo(life.awordlater.subscription.model.SubscriptionStatus.ACTIVE);
    monthly.alignPaidCoverage(
        SubscriptionPlan.MONTHLY,
        START,
        Instant.parse("2027-02-01T12:00:00Z"),
        START,
        SubscriptionPlan.YEARLY,
        MONTH_END,
        true);
    assertThat(monthly.getPendingPlan()).isEqualTo(SubscriptionPlan.YEARLY);
    assertThat(monthly.isPendingPlanConfirmed()).isTrue();
    assertThat(monthly.occupiesEntitlementSlot()).isTrue();
    assertThat(monthly.isExpiredAt(MONTH_END)).isFalse();
    monthly.alignPaidCoverage(SubscriptionPlan.MONTHLY, START, MONTH_END, START, null, null, false);
    assertThat(monthly.getPendingPlan()).isNull();
    monthly.renew(
        MONTH_END, Instant.parse("2027-02-01T12:00:00Z"), SubscriptionPlan.YEARLY, MONTH_END);
    assertThat(monthly.getPendingPlan()).isNull();
    SubscriptionEntity gapped =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-g2", START, MONTH_END);
    gapped.alignPaidCoverage(SubscriptionPlan.MONTHLY, START, april, START, null, null, false);
    gapped.renew(march, april, SubscriptionPlan.MONTHLY, march);
    assertThat(gapped.getExpiresAt()).isEqualTo(april);
    SubscriptionEntity grace =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-gr", START, MONTH_END);
    grace.enterGracePeriod(GRACE_END);
    assertThat(grace.grantsGraceAt(MONTH_END)).isTrue();
    grace.realignCoverageEnvelope(SubscriptionPlan.MONTHLY, START, april, START, null, null, false);
    assertThat(grace.getStatus())
        .isEqualTo(life.awordlater.subscription.model.SubscriptionStatus.GRACE_PERIOD);
    assertThat(grace.getGracePeriodUntil()).isEqualTo(GRACE_END);
    SubscriptionEntity expired =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-x", START, MONTH_END);
    expired.expire(MONTH_END);
    assertThatThrownBy(
            () ->
                expired.alignPaidCoverage(
                    SubscriptionPlan.MONTHLY, START, MONTH_END, START, null, null, false))
        .isInstanceOf(IllegalStateException.class);
  }
}
