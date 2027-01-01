package life.awordlater.subscription.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.subscription.model.PurchaseClaimResult;
import life.awordlater.subscription.model.RenewalRequestStatus;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import org.junit.jupiter.api.Test;

class SubscriptionRenewalRequestEntityTest {

  private static final Instant START = Instant.parse("2026-02-01T12:00:00Z");
  private static final Instant END = Instant.parse("2026-03-01T12:00:00Z");

  @Test
  void delayedChargeIsAcceptedAfterUnknownOutcome() {
    SubscriptionRenewalRequestEntity request = acceptedClaimed();
    request.markProviderOutcomeUnknown(request.getAttemptId());

    request.markCharged(request.getAttemptId(), chargedEvent());

    assertThat(request.getStatus()).isEqualTo(RenewalRequestStatus.CHARGED);
    assertThat(request.hasChargedMetadata()).isTrue();
    assertThat(request.chargedEvent().providerTransactionId()).isEqualTo("pt-1");
    assertThat(request.authorizedCharge()).isTrue();
    assertThat(request.inFlight()).isTrue();
  }

  @Test
  void unknownOutcomeWithoutChargeCannotBuildAChargedEvent() {
    SubscriptionRenewalRequestEntity request = acceptedClaimed();
    request.markProviderOutcomeUnknown(request.getAttemptId());

    assertThatThrownBy(request::chargedEvent).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(request::markReconciliationRequired)
        .isInstanceOf(IllegalStateException.class);
    assertThat(request.authorizedCharge()).isFalse();
    assertThat(request.inFlight()).isTrue();
  }

  @Test
  void staleAttemptCannotRecordACharge() {
    SubscriptionRenewalRequestEntity request = acceptedClaimed();
    request.markProviderOutcomeUnknown(request.getAttemptId());

    assertThatThrownBy(() -> request.markCharged(UUID.randomUUID(), chargedEvent()))
        .isInstanceOf(IllegalStateException.class);
    assertThat(request.getStatus()).isEqualTo(RenewalRequestStatus.PROVIDER_OUTCOME_UNKNOWN);
  }

  @Test
  void duplicateChargeAfterConfirmationIsIdempotent() {
    SubscriptionRenewalRequestEntity request = acceptedClaimed();
    request.markCharged(request.getAttemptId(), chargedEvent());
    request.markCharged(request.getAttemptId(), chargedEvent());

    assertThat(request.getStatus()).isEqualTo(RenewalRequestStatus.CHARGED);
  }

  @Test
  void claimCancelFailCompleteAndPeriodChecksCoverLifecycle() {
    SubscriptionRenewalRequestEntity unclaimed = accepted();
    assertThat(unclaimed.claim(UUID.randomUUID(), START)).isEqualTo(PurchaseClaimResult.REJECTED);
    assertThat(unclaimed.unclaimedExpired(START.plusSeconds(59))).isFalse();
    assertThat(unclaimed.unclaimedExpired(START.plusSeconds(60))).isTrue();
    assertThat(unclaimed.claim(unclaimed.getAttemptId(), START.plusSeconds(60)))
        .isEqualTo(PurchaseClaimResult.REJECTED);

    SubscriptionRenewalRequestEntity claimed = acceptedClaimed();
    assertThat(claimed.claim(claimed.getAttemptId(), START))
        .isEqualTo(PurchaseClaimResult.ALREADY_CLAIMED);
    assertThat(claimed.sameFingerprint("a".repeat(64))).isTrue();
    assertThat(claimed.sameFingerprint("b".repeat(64))).isFalse();
    assertThat(claimed.matchesPeriod(START, END)).isTrue();
    assertThat(claimed.matchesPeriod(START, START)).isFalse();
    claimed.markCharged(claimed.getAttemptId(), chargedEvent());
    claimed.markReconciliationRequired();
    claimed.markReconciliationRequired();
    claimed.markCompleted();
    claimed.markCompleted();
    assertThat(claimed.getStatus()).isEqualTo(RenewalRequestStatus.COMPLETED);
    assertThat(claimed.inFlight()).isFalse();
    assertThatThrownBy(claimed::markReconciliationRequired)
        .isInstanceOf(IllegalStateException.class);

    SubscriptionRenewalRequestEntity cancellable = accepted();
    cancellable.markCancelled();
    cancellable.markCancelled();
    assertThat(cancellable.getStatus()).isEqualTo(RenewalRequestStatus.CANCELLED);
    SubscriptionRenewalRequestEntity claimedCancel = acceptedClaimed();
    assertThatThrownBy(claimedCancel::markCancelled).isInstanceOf(IllegalStateException.class);

    SubscriptionRenewalRequestEntity failing = acceptedClaimed();
    failing.markFailed(failing.getAttemptId());
    failing.markFailed(failing.getAttemptId());
    assertThat(failing.getStatus()).isEqualTo(RenewalRequestStatus.FAILED);
    assertThatThrownBy(() -> failing.markFailed(UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class);
    SubscriptionRenewalRequestEntity charged = acceptedClaimed();
    charged.markCharged(charged.getAttemptId(), chargedEvent());
    assertThatThrownBy(() -> charged.markFailed(charged.getAttemptId()))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> acceptedClaimed().markCompleted())
        .isInstanceOf(IllegalStateException.class);
  }

  private static SubscriptionRenewalRequestEntity acceptedClaimed() {
    SubscriptionRenewalRequestEntity request = accepted();
    request.claim(request.getAttemptId(), START);
    return request;
  }

  private static SubscriptionRenewalRequestEntity accepted() {
    return SubscriptionRenewalRequestEntity.accept(
        UUID.randomUUID(),
        "renew-1",
        UUID.randomUUID(),
        SubscriptionProvider.MOCK,
        "ps-1",
        SubscriptionPlan.MONTHLY,
        START,
        END,
        "attempt-1",
        "a".repeat(64),
        START,
        START.plusSeconds(60));
  }

  private static VerifiedPaymentEvent chargedEvent() {
    return new VerifiedPaymentEvent(
        SubscriptionProvider.MOCK,
        "pe-1",
        "ps-1",
        "pt-1",
        null,
        SubscriptionEventType.RENEWAL_SUCCEEDED,
        SubscriptionPlan.MONTHLY,
        START,
        START,
        END,
        new BigDecimal("9.9900"),
        "USD");
  }
}
