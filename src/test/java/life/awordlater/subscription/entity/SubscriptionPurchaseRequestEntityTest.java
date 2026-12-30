package life.awordlater.subscription.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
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
            request.fingerprint());

    assertThat(stored.inFlight()).isTrue();
    assertThat(stored.sameFingerprint(request.fingerprint())).isTrue();
    assertThat(stored.sameFingerprint("0".repeat(64))).isFalse();
    assertThatThrownBy(stored::chargedEvent).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(stored::reopenFailed).isInstanceOf(IllegalStateException.class);

    stored.markCharged(monthlyEvent());
    assertThat(stored.getStatus()).isEqualTo(PurchaseRequestStatus.CHARGED);
    assertThat(stored.inFlight()).isTrue();
    VerifiedPaymentEvent reconstructed = stored.chargedEvent();
    assertThat(reconstructed.eventType()).isEqualTo(SubscriptionEventType.PURCHASE_SUCCEEDED);
    assertThat(reconstructed.providerTransactionId()).isEqualTo("txn-req-1");

    stored.markCompleted(UUID.fromString("22222222-2222-2222-2222-222222222222"));
    assertThat(stored.inFlight()).isFalse();
    assertThat(stored.chargedEvent().plan()).isEqualTo(SubscriptionPlan.MONTHLY);

    stored.markFailed();
    stored.reopenFailed();
    assertThat(stored.getStatus()).isEqualTo(PurchaseRequestStatus.ACCEPTED);
    assertThat(stored.getProviderEventId()).isNull();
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
            request.fingerprint());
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
