package life.awordlater.subscription.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.model.ProviderIdentifier;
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
  void purchaseIsIdempotentForTheSameReservationAndUsesSyntheticAmounts() {
    UUID owner = UUID.fromString("11111111-1111-1111-1111-111111111111");
    UUID reservation = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    PurchaseRequest request = new PurchaseRequest(owner, "req-1", SubscriptionPlan.MONTHLY);

    VerifiedPaymentEvent first = provider.purchase(request, reservation, NOW);
    VerifiedPaymentEvent second = provider.purchase(request, reservation, NOW);

    assertThat(second).isEqualTo(first);
    assertThat(provider.chargeCount()).isEqualTo(1);
    assertThat(first.eventType()).isEqualTo(SubscriptionEventType.PURCHASE_SUCCEEDED);
    assertThat(first.amount()).isEqualByComparingTo("9.9900");
    assertThat(first.periodEnd()).isEqualTo(Instant.parse("2026-02-15T12:00:00Z"));
    assertThat(first.providerEventId()).hasSizeLessThanOrEqualTo(ProviderIdentifier.MAX_LENGTH);
    assertThat(provider.conflict(first).fingerprint()).isNotEqualTo(first.fingerprint());
  }

  @Test
  void differentReservationsProduceIndependentProviderIdentities() {
    UUID firstOwner = UUID.fromString("11111111-1111-1111-1111-111111111111");
    UUID secondOwner = UUID.fromString("22222222-2222-2222-2222-222222222222");
    PurchaseRequest first = new PurchaseRequest(firstOwner, "12345", SubscriptionPlan.MONTHLY);
    PurchaseRequest second = new PurchaseRequest(secondOwner, "12345", SubscriptionPlan.MONTHLY);

    VerifiedPaymentEvent left =
        provider.purchase(first, UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"), NOW);
    VerifiedPaymentEvent right =
        provider.purchase(second, UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"), NOW);

    assertThat(left.providerEventId()).isNotEqualTo(right.providerEventId());
    assertThat(left.providerSubscriptionId()).isNotEqualTo(right.providerSubscriptionId());
    assertThat(left.providerTransactionId()).isNotEqualTo(right.providerTransactionId());
  }

  @Test
  void yearlyAndLifetimePurchasesUseCalendarBoundaries() {
    UUID owner = UUID.fromString("11111111-1111-1111-1111-111111111111");
    VerifiedPaymentEvent yearly =
        provider.purchase(
            new PurchaseRequest(owner, "req-y", SubscriptionPlan.YEARLY),
            UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc"),
            NOW);
    VerifiedPaymentEvent lifetime =
        provider.purchase(
            new PurchaseRequest(owner, "req-l", SubscriptionPlan.LIFETIME),
            UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd"),
            NOW);

    assertThat(yearly.periodEnd()).isEqualTo(Instant.parse("2027-01-15T12:00:00Z"));
    assertThat(lifetime.eventType()).isEqualTo(SubscriptionEventType.LIFETIME_ACTIVATED);
    assertThat(lifetime.periodStart()).isEqualTo(NOW);
    assertThat(lifetime.periodEnd()).isNull();
    assertThat(provider.chargeCount()).isEqualTo(2);
  }

  @Test
  void fullRefundRenewalAndRevocationReuseDeterministicEventIdentity() {
    VerifiedPaymentEvent firstRefund = provider.refundFull("sub-1", "txn-1", NOW);
    VerifiedPaymentEvent secondRefund = provider.refundFull("sub-1", "txn-1", NOW);
    assertThat(secondRefund).isEqualTo(firstRefund);

    Instant start = Instant.parse("2026-02-15T12:00:00Z");
    Instant end = Instant.parse("2026-03-15T12:00:00Z");
    assertThat(provider.renew("sub-1", SubscriptionPlan.MONTHLY, start, end, "attempt-0"))
        .isEqualTo(provider.renew("sub-1", SubscriptionPlan.MONTHLY, start, end, "attempt-0"));
    assertThat(
            provider
                .renew("sub-1", SubscriptionPlan.MONTHLY, start, end, "attempt-0")
                .providerTransactionId())
        .isNotEqualTo(
            provider
                .renew("sub-1", SubscriptionPlan.MONTHLY, start, end, "attempt-1")
                .providerTransactionId());
    assertThat(provider.revoke("sub-1", NOW)).isEqualTo(provider.revoke("sub-1", NOW));
    assertThat(
            provider.refundPartial("sub-1", "txn-1", "refund-a", "1.0000", NOW).providerEventId())
        .isNotEqualTo(
            provider.refundPartial("sub-1", "txn-1", "refund-b", "1.0000", NOW).providerEventId());
    assertThat(
            provider.refundPartial("sub-1", "txn-1", "refund-c", "1.0000", NOW).providerEventId())
        .isNotEqualTo(
            provider.refundPartial("sub-2", "txn-2", "refund-d", "1.0000", NOW).providerEventId());
  }

  @Test
  void restartedProviderDoesNotReuseProcessLocalEventCounters() {
    MockPaymentProvider restarted = new MockPaymentProvider(Clock.fixed(NOW, ZoneOffset.UTC));
    VerifiedPaymentEvent original =
        provider.purchase(
            new PurchaseRequest(
                UUID.fromString("11111111-1111-1111-1111-111111111111"),
                "req-1",
                SubscriptionPlan.MONTHLY),
            UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"),
            NOW);
    VerifiedPaymentEvent independent =
        restarted.refundPartial("sub-9", "txn-9", "refund-new", "1.0000", NOW);
    assertThat(independent.providerEventId()).isNotEqualTo(original.providerEventId());
  }

  @Test
  void failedPurchaseAndFailedRenewalStayDeterministicAndBounded() {
    UUID reservation = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
    PurchaseRequest request =
        new PurchaseRequest(
            UUID.fromString("11111111-1111-1111-1111-111111111111"),
            "req-fail",
            SubscriptionPlan.MONTHLY);
    VerifiedPaymentEvent failed = provider.failPurchase(request, reservation, NOW);
    assertThat(failed.eventType()).isEqualTo(SubscriptionEventType.PURCHASE_FAILED);
    assertThat(failed.providerEventId()).hasSizeLessThanOrEqualTo(ProviderIdentifier.MAX_LENGTH);
    Instant end = Instant.parse("2026-02-15T12:00:00Z");
    assertThat(provider.failRenewal("sub-1", SubscriptionPlan.MONTHLY, NOW, end, end))
        .isEqualTo(provider.failRenewal("sub-1", SubscriptionPlan.MONTHLY, NOW, end, end));
  }

  @Test
  void reusedRefundKeysReplayEquivalentCommandsAndRejectConflicts() {
    VerifiedPaymentEvent first =
        provider.refundPartial("sub-1", "txn-1", "refund-a", "2.0000", NOW);
    assertThat(provider.refundPartial("sub-1", "txn-1", "refund-a", "2.0000", NOW.plusSeconds(30)))
        .isEqualTo(first);
    assertThatThrownBy(() -> provider.refundPartial("sub-1", "txn-1", "refund-a", "7.0000", NOW))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    assertThatThrownBy(() -> provider.refundPartial("sub-2", "txn-1", "refund-a", "2.0000", NOW))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.EVENT_PAYLOAD_CONFLICT);
    assertThatThrownBy(() -> provider.refundPartial("sub-1", "txn-9", "refund-a", "2.0000", NOW))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(() -> provider.refundPartial("sub-1", "txn-1", "refund-a", "0.0000", NOW))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.INVALID_REFUND);
    assertThat(provider.refundFull("sub-1", "txn-full", NOW))
        .isEqualTo(provider.refundFull("sub-1", "txn-full", NOW.plusSeconds(5)));
    assertThatThrownBy(() -> provider.refundFull("sub-other", "txn-full", NOW))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.EVENT_PAYLOAD_CONFLICT);
  }
}
