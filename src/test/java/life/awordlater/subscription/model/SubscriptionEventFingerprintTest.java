package life.awordlater.subscription.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class SubscriptionEventFingerprintTest {

  private static final Instant OCCURRED = Instant.parse("2026-01-01T12:00:00.123456789Z");

  @Test
  void identicalCanonicalInputsProduceTheSameFingerprint() {
    String first = fingerprint("evt-1", new BigDecimal("10.50"));
    String second = fingerprint("evt-1", new BigDecimal("10.5000"));

    assertThat(first).isEqualTo(second);
    assertThat(SubscriptionEventFingerprint.isValid(first)).isTrue();
    assertThat(first).hasSize(64);
    assertThat(first).isEqualTo("bfb0bcf4f433fe7c07d04ac2bf93510bfa2dd6b865e39f83c042efc0676f8f63");
  }

  @Test
  void canonicalFingerprintIncludesEveryDigestField() {
    String missingOptionalFields =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            null,
            null,
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            null,
            OCCURRED,
            null,
            null,
            null,
            null);

    assertThat(missingOptionalFields)
        .isEqualTo("b77bab913a988e90addbd1adc49817832980f098edf27678b6db0656ad65dfc6");
  }

  @Test
  void differentEventIdentityProducesADifferentFingerprint() {
    assertThat(fingerprint("evt-1", new BigDecimal("10.50")))
        .isNotEqualTo(fingerprint("evt-2", new BigDecimal("10.50")));
  }

  @Test
  void optionalCanonicalFieldsChangeTheFingerprint() {
    String baseline = fingerprint("evt-1", new BigDecimal("10.50"));
    String differentPlan =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            "sub-1",
            "txn-1",
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            SubscriptionPlan.YEARLY,
            OCCURRED,
            Instant.parse("2026-01-01T12:00:00Z"),
            Instant.parse("2026-02-01T12:00:00Z"),
            new BigDecimal("10.50"),
            "USD");
    String differentAmount = fingerprint("evt-1", new BigDecimal("11.50"));
    String differentCurrency =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            "sub-1",
            "txn-1",
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            OCCURRED,
            Instant.parse("2026-01-01T12:00:00Z"),
            Instant.parse("2026-02-01T12:00:00Z"),
            new BigDecimal("10.50"),
            "EUR");
    String missingOptionalFields =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            null,
            null,
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            null,
            OCCURRED,
            null,
            null,
            null,
            null);
    String sameMicros =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            "sub-1",
            "txn-1",
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            Instant.parse("2026-01-01T12:00:00.123456001Z"),
            Instant.parse("2026-01-01T12:00:00Z"),
            Instant.parse("2026-02-01T12:00:00Z"),
            new BigDecimal("10.50"),
            "USD");
    String differentOccurredAt =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            "sub-1",
            "txn-1",
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            Instant.parse("2026-01-01T12:00:01Z"),
            Instant.parse("2026-01-01T12:00:00Z"),
            Instant.parse("2026-02-01T12:00:00Z"),
            new BigDecimal("10.50"),
            "USD");
    String differentSubscriptionId =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            "sub-2",
            "txn-1",
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            OCCURRED,
            Instant.parse("2026-01-01T12:00:00Z"),
            Instant.parse("2026-02-01T12:00:00Z"),
            new BigDecimal("10.50"),
            "USD");
    String differentTransactionId =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            "sub-1",
            "txn-2",
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            OCCURRED,
            Instant.parse("2026-01-01T12:00:00Z"),
            Instant.parse("2026-02-01T12:00:00Z"),
            new BigDecimal("10.50"),
            "USD");
    String differentEventType =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            "sub-1",
            "txn-1",
            SubscriptionEventType.RENEWAL_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            OCCURRED,
            Instant.parse("2026-01-01T12:00:00Z"),
            Instant.parse("2026-02-01T12:00:00Z"),
            new BigDecimal("10.50"),
            "USD");
    String differentPeriodStart =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            "sub-1",
            "txn-1",
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            OCCURRED,
            Instant.parse("2026-01-02T12:00:00Z"),
            Instant.parse("2026-02-01T12:00:00Z"),
            new BigDecimal("10.50"),
            "USD");
    String differentPeriodEnd =
        SubscriptionEventFingerprint.sha256(
            SubscriptionProvider.MOCK,
            "evt-1",
            "sub-1",
            "txn-1",
            SubscriptionEventType.PURCHASE_SUCCEEDED,
            SubscriptionPlan.MONTHLY,
            OCCURRED,
            Instant.parse("2026-01-01T12:00:00Z"),
            Instant.parse("2026-03-01T12:00:00Z"),
            new BigDecimal("10.50"),
            "USD");

    assertThat(differentPlan).isNotEqualTo(baseline);
    assertThat(differentAmount).isNotEqualTo(baseline);
    assertThat(differentCurrency).isNotEqualTo(baseline);
    assertThat(missingOptionalFields).isNotEqualTo(baseline);
    assertThat(sameMicros).isEqualTo(baseline);
    assertThat(differentOccurredAt).isNotEqualTo(baseline);
    assertThat(differentSubscriptionId).isNotEqualTo(baseline);
    assertThat(differentTransactionId).isNotEqualTo(baseline);
    assertThat(differentEventType).isNotEqualTo(baseline);
    assertThat(differentPeriodStart).isNotEqualTo(baseline);
    assertThat(differentPeriodEnd).isNotEqualTo(baseline);
    assertThat(SubscriptionEventFingerprint.isValid(missingOptionalFields)).isTrue();
  }

  @Test
  void rejectsInvalidIdentifiersAndAmountsBeforeFingerprinting() {
    assertThatThrownBy(() -> fingerprint(" evt-1", new BigDecimal("10.50")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> fingerprint("evt-1 ", new BigDecimal("10.50")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> fingerprint("evt-1", new BigDecimal("1.00001")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(fingerprint("Evt-1", new BigDecimal("10.50")))
        .isNotEqualTo(fingerprint("evt-1", new BigDecimal("10.50")));
  }

  @Test
  void rejectsInvalidFingerprintFormat() {
    assertThat(SubscriptionEventFingerprint.isValid("a".repeat(63))).isFalse();
    assertThat(SubscriptionEventFingerprint.isValid("A".repeat(64))).isFalse();
    assertThat(SubscriptionEventFingerprint.isValid("g".repeat(64))).isFalse();
    assertThatThrownBy(() -> SubscriptionEventFingerprint.requireValid("short"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static String fingerprint(String eventId, BigDecimal amount) {
    return SubscriptionEventFingerprint.sha256(
        SubscriptionProvider.MOCK,
        eventId,
        "sub-1",
        "txn-1",
        SubscriptionEventType.PURCHASE_SUCCEEDED,
        SubscriptionPlan.MONTHLY,
        OCCURRED,
        Instant.parse("2026-01-01T12:00:00Z"),
        Instant.parse("2026-02-01T12:00:00Z"),
        amount,
        "USD");
  }
}
