package life.awordlater.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.subscription.entity.SubscriptionTransactionEntity;
import life.awordlater.subscription.model.SubscriptionEventFingerprint;
import life.awordlater.subscription.model.SubscriptionEventOrigin;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionTransactionStatus;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import org.junit.jupiter.api.Test;

class FinancialEquivalencePolicyTest {

  private static final Instant START = Instant.parse("2026-01-01T12:00:00.123456789Z");
  private static final Instant END = Instant.parse("2026-02-01T12:00:00.123456789Z");
  private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID SUBSCRIPTION = UUID.fromString("22222222-2222-2222-2222-222222222222");

  @Test
  void equivalentPaymentsIgnoreMonetaryScaleAndSubMicrosecondTimestamps() {
    SubscriptionTransactionEntity stored = storedPayment(new BigDecimal("9.9900"));
    VerifiedPaymentEvent event = payment(new BigDecimal("9.99"), START.plusNanos(1), END);
    assertThat(FinancialEquivalencePolicy.equivalent(stored, event)).isTrue();
  }

  @Test
  void conflictingPlanAmountCurrencyCoverageOrSubscriptionAreDetected() {
    SubscriptionTransactionEntity stored = storedPayment(new BigDecimal("9.9900"));
    assertThat(
            FinancialEquivalencePolicy.equivalent(
                stored,
                payment(SubscriptionPlan.YEARLY, new BigDecimal("9.9900"), START, END, "ps")))
        .isFalse();
    assertThat(
            FinancialEquivalencePolicy.equivalent(
                stored,
                payment(SubscriptionPlan.MONTHLY, new BigDecimal("8.0000"), START, END, "ps")))
        .isFalse();
    assertThat(
            FinancialEquivalencePolicy.equivalent(
                stored,
                new VerifiedPaymentEvent(
                    SubscriptionProvider.MOCK,
                    "evt-2",
                    "ps",
                    "txn-1",
                    null,
                    SubscriptionEventType.PURCHASE_SUCCEEDED,
                    SubscriptionPlan.MONTHLY,
                    START,
                    START,
                    END,
                    new BigDecimal("9.9900"),
                    "EUR")))
        .isFalse();
    assertThat(
            FinancialEquivalencePolicy.equivalent(
                stored,
                payment(
                    SubscriptionPlan.MONTHLY,
                    new BigDecimal("9.9900"),
                    START.plusSeconds(1),
                    END,
                    "ps")))
        .isFalse();
    assertThat(
            FinancialEquivalencePolicy.equivalent(
                stored,
                payment(SubscriptionPlan.MONTHLY, new BigDecimal("9.9900"), START, END, "other")))
        .isFalse();
  }

  @Test
  void refundsTreatNullAmountAndCurrencyAsDerivedEquivalence() {
    SubscriptionTransactionEntity stored = storedRefund();
    VerifiedPaymentEvent derived =
        new VerifiedPaymentEvent(
            SubscriptionProvider.MOCK,
            "refund-2",
            "ps",
            "rftx",
            "txn-1",
            SubscriptionEventType.REFUND_FULL,
            null,
            START,
            null,
            null,
            null,
            null);
    assertThat(FinancialEquivalencePolicy.equivalent(stored, derived)).isTrue();
    VerifiedPaymentEvent otherOriginal =
        new VerifiedPaymentEvent(
            SubscriptionProvider.MOCK,
            "refund-3",
            "ps",
            "rftx",
            "txn-other",
            SubscriptionEventType.REFUND_FULL,
            null,
            START,
            null,
            null,
            null,
            null);
    assertThat(FinancialEquivalencePolicy.equivalent(stored, otherOriginal)).isFalse();
    VerifiedPaymentEvent supplied =
        new VerifiedPaymentEvent(
            SubscriptionProvider.MOCK,
            "refund-4",
            "ps",
            "rftx",
            "txn-1",
            SubscriptionEventType.REFUND_FULL,
            null,
            START,
            null,
            null,
            new BigDecimal("9.9900"),
            "USD");
    assertThat(FinancialEquivalencePolicy.equivalent(stored, supplied)).isTrue();
    VerifiedPaymentEvent wrongAmount =
        new VerifiedPaymentEvent(
            SubscriptionProvider.MOCK,
            "refund-5",
            "ps",
            "rftx",
            "txn-1",
            SubscriptionEventType.REFUND_FULL,
            null,
            START,
            null,
            null,
            new BigDecimal("1.0000"),
            "USD");
    assertThat(FinancialEquivalencePolicy.equivalent(stored, wrongAmount)).isFalse();
    VerifiedPaymentEvent otherSubscription =
        new VerifiedPaymentEvent(
            SubscriptionProvider.MOCK,
            "refund-6",
            "other-ps",
            "rftx",
            "txn-1",
            SubscriptionEventType.REFUND_FULL,
            null,
            START,
            null,
            null,
            null,
            null);
    assertThat(FinancialEquivalencePolicy.equivalent(stored, otherSubscription)).isFalse();
  }

  @Test
  void paymentEquivalenceRejectsProviderTypeAndNullCoverageMismatches() {
    SubscriptionTransactionEntity stored = storedPayment(new BigDecimal("9.9900"));
    VerifiedPaymentEvent otherType =
        new VerifiedPaymentEvent(
            SubscriptionProvider.MOCK,
            "evt-9",
            "ps",
            "txn-1",
            null,
            SubscriptionEventType.RENEWAL_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            START,
            START,
            END,
            new BigDecimal("9.9900"),
            "USD");
    assertThat(FinancialEquivalencePolicy.equivalent(stored, otherType)).isFalse();
    SubscriptionTransactionEntity missingCoverage =
        SubscriptionTransactionEntity.builder()
            .ownerId(OWNER)
            .subscriptionId(SUBSCRIPTION)
            .provider(SubscriptionProvider.MOCK)
            .providerEventId("evt-1")
            .providerTransactionId("txn-1")
            .eventFingerprint(stored.getEventFingerprint())
            .eventOrigin(SubscriptionEventOrigin.PROVIDER)
            .eventType(SubscriptionEventType.PURCHASE_SUCCEEDED)
            .status(SubscriptionTransactionStatus.APPLIED)
            .amount(new BigDecimal("9.9900"))
            .currency("USD")
            .occurredAt(START)
            .recordedAt(START)
            .purchasedPlan(SubscriptionPlan.MONTHLY)
            .providerSubscriptionId("ps")
            .build();
    assertThat(
            FinancialEquivalencePolicy.equivalent(
                missingCoverage, payment(new BigDecimal("9.9900"), START, END)))
        .isFalse();
  }

  @Test
  void missingMandatoryPaymentIdentifiersAreRejected() {
    VerifiedPaymentEvent missingPeriod =
        new VerifiedPaymentEvent(
            SubscriptionProvider.MOCK,
            "evt",
            "ps",
            "txn",
            null,
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            START,
            null,
            END,
            new BigDecimal("9.9900"),
            "USD");
    assertThat(FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(missingPeriod)).isTrue();
    assertThat(
            FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(
                payment(new BigDecimal("9.9900"), START, END)))
        .isFalse();
    assertThat(
            FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(
                new VerifiedPaymentEvent(
                    SubscriptionProvider.MOCK,
                    "life",
                    "ps",
                    null,
                    null,
                    SubscriptionEventType.LIFETIME_ACTIVATED,
                    SubscriptionPlan.LIFETIME,
                    START,
                    null,
                    null,
                    new BigDecimal("199.9900"),
                    "USD")))
        .isTrue();
    assertThat(
            FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(
                new VerifiedPaymentEvent(
                    SubscriptionProvider.MOCK,
                    "life-plan",
                    "ps",
                    "txn",
                    null,
                    SubscriptionEventType.LIFETIME_ACTIVATED,
                    null,
                    START,
                    null,
                    null,
                    new BigDecimal("199.9900"),
                    "USD")))
        .isTrue();
    assertThat(
            FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(
                new VerifiedPaymentEvent(
                    SubscriptionProvider.MOCK,
                    "life-amt",
                    "ps",
                    "txn",
                    null,
                    SubscriptionEventType.LIFETIME_ACTIVATED,
                    SubscriptionPlan.LIFETIME,
                    START,
                    null,
                    null,
                    null,
                    null)))
        .isTrue();
    assertThat(
            FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(
                new VerifiedPaymentEvent(
                    SubscriptionProvider.MOCK,
                    "life-sub",
                    null,
                    "txn",
                    null,
                    SubscriptionEventType.LIFETIME_ACTIVATED,
                    SubscriptionPlan.LIFETIME,
                    START,
                    null,
                    null,
                    new BigDecimal("199.9900"),
                    "USD")))
        .isTrue();
    assertThat(
            FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(
                new VerifiedPaymentEvent(
                    SubscriptionProvider.MOCK,
                    "refund",
                    "ps",
                    "rftx",
                    null,
                    SubscriptionEventType.REFUND_FULL,
                    null,
                    START,
                    null,
                    null,
                    null,
                    null)))
        .isTrue();
    assertThat(
            FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(
                new VerifiedPaymentEvent(
                    SubscriptionProvider.MOCK,
                    "fail",
                    "ps",
                    "txn",
                    null,
                    SubscriptionEventType.PURCHASE_FAILED,
                    SubscriptionPlan.MONTHLY,
                    START,
                    null,
                    null,
                    null,
                    null)))
        .isFalse();
    assertThat(
            FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(
                new VerifiedPaymentEvent(
                    SubscriptionProvider.MOCK,
                    "life-ok",
                    "ps",
                    "txn",
                    null,
                    SubscriptionEventType.LIFETIME_ACTIVATED,
                    SubscriptionPlan.LIFETIME,
                    START,
                    START,
                    null,
                    new BigDecimal("199.9900"),
                    "USD")))
        .isFalse();
    assertThat(
            FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(
                new VerifiedPaymentEvent(
                    SubscriptionProvider.MOCK,
                    "life-start",
                    "ps",
                    "txn",
                    null,
                    SubscriptionEventType.LIFETIME_ACTIVATED,
                    SubscriptionPlan.LIFETIME,
                    START,
                    null,
                    null,
                    new BigDecimal("199.9900"),
                    "USD")))
        .isTrue();
    assertThat(
            FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(
                new VerifiedPaymentEvent(
                    SubscriptionProvider.MOCK,
                    "life-end",
                    "ps",
                    "txn",
                    null,
                    SubscriptionEventType.LIFETIME_ACTIVATED,
                    SubscriptionPlan.LIFETIME,
                    START,
                    START,
                    END,
                    new BigDecimal("199.9900"),
                    "USD")))
        .isTrue();
    assertThat(
            FinancialEquivalencePolicy.missingMandatoryPaymentIdentity(
                new VerifiedPaymentEvent(
                    SubscriptionProvider.MOCK,
                    "refund-ok",
                    "ps",
                    "rftx",
                    "txn",
                    SubscriptionEventType.REFUND_PARTIAL,
                    null,
                    START,
                    null,
                    null,
                    new BigDecimal("1.0000"),
                    "USD")))
        .isFalse();
  }

  @Test
  void equivalentTreatsMatchingNullAmountsAndRejectsSingleNullAmount() {
    SubscriptionTransactionEntity stored = storedRefund();
    VerifiedPaymentEvent bothMissing =
        new VerifiedPaymentEvent(
            SubscriptionProvider.MOCK,
            "refund-null",
            "ps",
            "rftx",
            "txn-1",
            SubscriptionEventType.REFUND_FULL,
            null,
            START,
            null,
            null,
            null,
            null);
    assertThat(FinancialEquivalencePolicy.equivalent(stored, bothMissing)).isTrue();
    SubscriptionTransactionEntity missingAmount =
        SubscriptionTransactionEntity.builder()
            .ownerId(OWNER)
            .subscriptionId(SUBSCRIPTION)
            .provider(SubscriptionProvider.MOCK)
            .providerEventId("evt-1")
            .providerTransactionId("txn-1")
            .eventFingerprint(storedPayment(new BigDecimal("9.9900")).getEventFingerprint())
            .eventOrigin(SubscriptionEventOrigin.PROVIDER)
            .eventType(SubscriptionEventType.PURCHASE_SUCCEEDED)
            .status(SubscriptionTransactionStatus.APPLIED)
            .occurredAt(START)
            .recordedAt(START)
            .coverageStartAt(START)
            .coverageEndAt(END)
            .purchasedPlan(SubscriptionPlan.MONTHLY)
            .providerSubscriptionId("ps")
            .build();
    assertThat(
            FinancialEquivalencePolicy.equivalent(
                missingAmount, payment(new BigDecimal("9.9900"), START, END)))
        .isFalse();
  }

  private static SubscriptionTransactionEntity storedPayment(BigDecimal amount) {
    String fingerprint =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            "ps",
            "txn-1",
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            START,
            START,
            END,
            amount,
            "USD");
    return SubscriptionTransactionEntity.builder()
        .ownerId(OWNER)
        .subscriptionId(SUBSCRIPTION)
        .provider(SubscriptionProvider.MOCK)
        .providerEventId("evt-1")
        .providerTransactionId("txn-1")
        .eventFingerprint(fingerprint)
        .eventOrigin(SubscriptionEventOrigin.PROVIDER)
        .eventType(SubscriptionEventType.PURCHASE_SUCCEEDED)
        .status(SubscriptionTransactionStatus.APPLIED)
        .amount(amount)
        .currency("USD")
        .occurredAt(START)
        .recordedAt(START)
        .coverageStartAt(START)
        .coverageEndAt(END)
        .purchasedPlan(SubscriptionPlan.MONTHLY)
        .providerSubscriptionId("ps")
        .build();
  }

  private static SubscriptionTransactionEntity storedRefund() {
    String fingerprint =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "refund-1",
            "ps",
            "rftx",
            SubscriptionEventType.REFUND_FULL,
            null,
            START,
            null,
            null,
            new BigDecimal("9.9900"),
            "USD");
    return SubscriptionTransactionEntity.builder()
        .ownerId(OWNER)
        .subscriptionId(SUBSCRIPTION)
        .provider(SubscriptionProvider.MOCK)
        .providerEventId("refund-1")
        .providerTransactionId("rftx")
        .eventFingerprint(fingerprint)
        .eventOrigin(SubscriptionEventOrigin.PROVIDER)
        .eventType(SubscriptionEventType.REFUND_FULL)
        .status(SubscriptionTransactionStatus.APPLIED)
        .amount(new BigDecimal("9.9900"))
        .currency("USD")
        .occurredAt(START)
        .recordedAt(START)
        .originalProviderTransactionId("txn-1")
        .providerSubscriptionId("ps")
        .build();
  }

  private static VerifiedPaymentEvent payment(BigDecimal amount, Instant start, Instant end) {
    return payment(SubscriptionPlan.MONTHLY, amount, start, end, "ps");
  }

  private static VerifiedPaymentEvent payment(
      SubscriptionPlan plan, BigDecimal amount, Instant start, Instant end, String subscriptionId) {
    return new VerifiedPaymentEvent(
        SubscriptionProvider.MOCK,
        "evt-2",
        subscriptionId,
        "txn-1",
        null,
        SubscriptionEventType.PURCHASE_SUCCEEDED,
        plan,
        start,
        start,
        end,
        amount,
        "USD");
  }
}
