package life.awordlater.subscription.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.subscription.model.PurchaseClaimResult;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.PurchaseRequestStatus;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import org.junit.jupiter.api.Test;

class SubscriptionPurchaseRequestEntityTest {

  private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");

  @Test
  void chargedRequestsReconstructEventsAndFailedRequestsCanReopen() {
    PurchaseRequest request = new PurchaseRequest(OWNER, "req-1", SubscriptionPlan.MONTHLY);
    SubscriptionPurchaseRequestEntity stored =
        SubscriptionPurchaseRequestEntity.accept(
            OWNER,
            request.requestId(),
            request.plan(),
            SubscriptionProvider.MOCK,
            request.fingerprint(),
            NOW,
            NOW.plusSeconds(900));

    assertThat(stored.inFlight()).isTrue();
    assertThat(stored.sameFingerprint(request.fingerprint())).isTrue();
    assertThat(stored.sameFingerprint("0".repeat(64))).isFalse();
    assertThatThrownBy(stored::chargedEvent).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> stored.reopenFailed(NOW, NOW.plusSeconds(1800)))
        .isInstanceOf(IllegalStateException.class);

    stored.markCharged(monthlyEvent());
    assertThat(stored.getStatus()).isEqualTo(PurchaseRequestStatus.CHARGED);
    assertThat(stored.inFlight()).isTrue();
    VerifiedPaymentEvent reconstructed = stored.chargedEvent();
    assertThat(reconstructed.eventType()).isEqualTo(SubscriptionEventType.PURCHASE_SUCCEEDED);
    assertThat(reconstructed.providerTransactionId()).isEqualTo("txn-req-1");

    stored.markCompleted(UUID.fromString("22222222-2222-2222-2222-222222222222"));
    assertThat(stored.inFlight()).isFalse();
    assertThat(stored.chargedEvent().plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThatThrownBy(stored::markFailed).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void failedRequestsCanReopenWithoutLosingTheReservationIdentity() {
    PurchaseRequest request = new PurchaseRequest(OWNER, "req-f", SubscriptionPlan.MONTHLY);
    SubscriptionPurchaseRequestEntity stored =
        SubscriptionPurchaseRequestEntity.accept(
            OWNER,
            request.requestId(),
            request.plan(),
            SubscriptionProvider.MOCK,
            request.fingerprint(),
            NOW,
            NOW.plusSeconds(900));
    stored.markFailed();
    UUID previousAttempt = stored.getAttemptId();
    stored.reopenFailed(NOW, NOW.plusSeconds(1800));
    assertThat(stored.getStatus()).isEqualTo(PurchaseRequestStatus.ACCEPTED);
    assertThat(stored.getProviderEventId()).isNull();
    assertThat(stored.getAttemptId()).isNotEqualTo(previousAttempt);
    assertThat(stored.claim(previousAttempt, NOW)).isEqualTo(PurchaseClaimResult.REJECTED);
  }

  @Test
  void claimRejectsExpiredUnclaimedReservationsAndStaleAttempts() {
    PurchaseRequest request = new PurchaseRequest(OWNER, "req-c", SubscriptionPlan.MONTHLY);
    SubscriptionPurchaseRequestEntity stored =
        SubscriptionPurchaseRequestEntity.accept(
            OWNER,
            request.requestId(),
            request.plan(),
            SubscriptionProvider.MOCK,
            request.fingerprint(),
            NOW,
            NOW.plusSeconds(900));
    assertThat(stored.claim(stored.getAttemptId(), NOW.plusSeconds(900)))
        .isEqualTo(PurchaseClaimResult.REJECTED);
    assertThat(stored.claim(UUID.randomUUID(), NOW)).isEqualTo(PurchaseClaimResult.REJECTED);
    assertThat(stored.claim(stored.getAttemptId(), NOW)).isEqualTo(PurchaseClaimResult.ACQUIRED);
    assertThat(stored.claim(stored.getAttemptId(), NOW.plusSeconds(1)))
        .isEqualTo(PurchaseClaimResult.ALREADY_CLAIMED);
    UUID stale = stored.getAttemptId();
    stored.markFailed();
    stored.reopenFailed(NOW.plusSeconds(2), NOW.plusSeconds(1800));
    assertThatThrownBy(() -> stored.markCharged(stale, monthlyEvent()))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> stored.markFailed(stale)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void lifetimeChargedRequestsReconstructLifetimeActivation() {
    PurchaseRequest request = new PurchaseRequest(OWNER, "req-l", SubscriptionPlan.LIFETIME);
    SubscriptionPurchaseRequestEntity stored =
        SubscriptionPurchaseRequestEntity.accept(
            OWNER,
            request.requestId(),
            request.plan(),
            SubscriptionProvider.MOCK,
            request.fingerprint(),
            NOW,
            NOW.plusSeconds(900));
    stored.markCharged(
        new VerifiedPaymentEvent(
            SubscriptionProvider.MOCK,
            "purchase-req-l",
            "sub-req-l",
            "txn-req-l",
            null,
            SubscriptionEventType.LIFETIME_ACTIVATED,
            SubscriptionPlan.LIFETIME,
            NOW,
            null,
            null,
            new BigDecimal("199.9900"),
            "USD"));
    assertThat(stored.chargedEvent().eventType())
        .isEqualTo(SubscriptionEventType.LIFETIME_ACTIVATED);
  }

  @Test
  void reservationRecoveryGuardsRejectIllegalTerminalTransitions() {
    PurchaseRequest request = new PurchaseRequest(OWNER, "req-r", SubscriptionPlan.MONTHLY);
    SubscriptionPurchaseRequestEntity stored =
        SubscriptionPurchaseRequestEntity.accept(
            OWNER,
            request.requestId(),
            request.plan(),
            SubscriptionProvider.MOCK,
            request.fingerprint(),
            NOW,
            NOW.plusSeconds(900));

    assertThat(stored.unclaimedExpired(NOW.plusSeconds(899))).isFalse();
    assertThat(stored.unclaimedExpired(NOW.plusSeconds(900))).isTrue();
    stored.claim(NOW);
    stored.claim(NOW.plusSeconds(1));
    assertThat(stored.unclaimedExpired(NOW.plusSeconds(901))).isFalse();
    assertThatThrownBy(() -> stored.markCompleted(UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(stored::markReconciliationRequired)
        .isInstanceOf(IllegalStateException.class);

    stored.markCharged(monthlyEvent());
    stored.markCharged(monthlyEvent());
    stored.markReconciliationRequired();
    stored.markReconciliationRequired();
    assertThat(stored.getStatus()).isEqualTo(PurchaseRequestStatus.RECONCILIATION_REQUIRED);
    assertThat(stored.chargedEvent().providerEventId()).isEqualTo("purchase-req-1");
    stored.markCompleted(UUID.fromString("22222222-2222-2222-2222-222222222222"));
    stored.markCompleted(UUID.fromString("22222222-2222-2222-2222-222222222222"));
    assertThatThrownBy(
            () -> stored.markCompleted(UUID.fromString("33333333-3333-3333-3333-333333333333")))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(stored::markReconciliationRequired)
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(stored::markFailed).isInstanceOf(IllegalStateException.class);
  }

  private static VerifiedPaymentEvent monthlyEvent() {
    return new VerifiedPaymentEvent(
        SubscriptionProvider.MOCK,
        "purchase-req-1",
        "sub-req-1",
        "txn-req-1",
        null,
        SubscriptionEventType.PURCHASE_SUCCEEDED,
        SubscriptionPlan.MONTHLY,
        NOW,
        NOW,
        Instant.parse("2026-02-15T12:00:00Z"),
        new BigDecimal("9.9900"),
        "USD");
  }
}
