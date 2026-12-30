package life.awordlater.subscription.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import org.junit.jupiter.api.Test;

class MockPaymentProviderTest {

  private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");
  private final MockPaymentProvider provider =
      new MockPaymentProvider(Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void purchaseIsIdempotentForTheSameRequestAndUsesSyntheticAmounts() {
    UUID owner = UUID.fromString("11111111-1111-1111-1111-111111111111");
    PurchaseRequest request = new PurchaseRequest(owner, "req-1", SubscriptionPlan.MONTHLY);

    VerifiedPaymentEvent first = provider.purchase(request);
    VerifiedPaymentEvent second = provider.purchase(request);

    assertThat(second).isEqualTo(first);
    assertThat(provider.chargeCount()).isEqualTo(1);
    assertThat(first.eventType()).isEqualTo(SubscriptionEventType.PURCHASE_SUCCEEDED);
    assertThat(first.amount()).isEqualByComparingTo("9.9900");
    assertThat(first.periodEnd()).isEqualTo(Instant.parse("2026-02-15T12:00:00Z"));
    assertThat(provider.conflict(first).fingerprint()).isNotEqualTo(first.fingerprint());
  }

  @Test
  void yearlyAndLifetimePurchasesUseCalendarBoundaries() {
    UUID owner = UUID.fromString("11111111-1111-1111-1111-111111111111");
    VerifiedPaymentEvent yearly =
        provider.purchase(new PurchaseRequest(owner, "req-y", SubscriptionPlan.YEARLY));
    VerifiedPaymentEvent lifetime =
        provider.purchase(new PurchaseRequest(owner, "req-l", SubscriptionPlan.LIFETIME));

    assertThat(yearly.periodEnd()).isEqualTo(Instant.parse("2027-01-15T12:00:00Z"));
    assertThat(lifetime.eventType()).isEqualTo(SubscriptionEventType.LIFETIME_ACTIVATED);
    assertThat(lifetime.periodEnd()).isNull();
    assertThat(provider.chargeCount()).isEqualTo(2);
  }

  @Test
  void fullRefundRenewalAndRevocationReuseDeterministicEventIdentity() {
    VerifiedPaymentEvent firstRefund = provider.refundFull("sub-1", "txn-1");
    VerifiedPaymentEvent secondRefund = provider.refundFull("sub-1", "txn-1");
    assertThat(secondRefund).isEqualTo(firstRefund);

    Instant start = Instant.parse("2026-02-15T12:00:00Z");
    Instant end = Instant.parse("2026-03-15T12:00:00Z");
    assertThat(provider.renew("sub-1", SubscriptionPlan.MONTHLY, start, end))
        .isEqualTo(provider.renew("sub-1", SubscriptionPlan.MONTHLY, start, end));
    assertThat(provider.revoke("sub-1")).isEqualTo(provider.revoke("sub-1"));
  }
}
