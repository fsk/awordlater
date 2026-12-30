package life.awordlater.subscription.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import life.awordlater.subscription.model.SubscriptionEventOrigin;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionTransactionStatus;
import org.junit.jupiter.api.Test;

class SubscriptionTransactionEntityTest {

  private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID SUBSCRIPTION = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final Instant OCCURRED = Instant.parse("2026-01-01T12:00:00Z");
  private static final String FINGERPRINT = "a".repeat(64);

  @Test
  void constructsImmutableHistoryAndDistinguishesZeroFromAbsentAmount() {
    SubscriptionTransactionEntity paid = purchase(new BigDecimal("9.9900"), "USD");
    SubscriptionTransactionEntity free = purchase(BigDecimal.ZERO, "USD");
    SubscriptionTransactionEntity absent = purchase(null, null);

    assertThat(paid.getAmount()).isEqualByComparingTo("9.9900");
    assertThat(paid.getCurrency()).isEqualTo("USD");
    assertThat(paid.getProviderEventId()).isEqualTo("evt-1");
    assertThat(paid.getProviderTransactionId()).isEqualTo("txn-1");
    assertThat(free.getAmount()).isEqualByComparingTo("0");
    assertThat(absent.getAmount()).isNull();
    assertThat(absent.getCurrency()).isNull();
    assertThat(paid.sameFingerprint(FINGERPRINT)).isTrue();
    assertThat(paid.sameFingerprint("b".repeat(64))).isFalse();
    SubscriptionTransactionEntity preserved =
        builder().providerEventId("Evt-Trim").providerTransactionId("Txn-Trim").build();
    assertThat(preserved.getProviderEventId()).isEqualTo("Evt-Trim");
    assertThat(preserved.getProviderTransactionId()).isEqualTo("Txn-Trim");
    assertThatThrownBy(
            () -> builder().providerEventId("  evt-trim  ").providerTransactionId("txn-1").build())
        .isInstanceOf(IllegalArgumentException.class);
    SubscriptionTransactionEntity withoutTransactionId =
        builder().providerTransactionId(null).build();
    assertThat(withoutTransactionId.getProviderTransactionId()).isNull();
  }

  @Test
  void rejectsInvalidMoneyCurrencyFingerprintAndIdentifiers() {
    assertThatThrownBy(() -> purchase(new BigDecimal("-0.01"), "USD"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> purchase(new BigDecimal("1.23456"), "USD"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> purchase(new BigDecimal("1000000000000000"), "USD"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(purchase(new BigDecimal("999999999999999.9999"), "USD").getAmount())
        .isEqualByComparingTo("999999999999999.9999");
    assertThat(purchase(new BigDecimal("0"), "USD").getAmount()).isEqualByComparingTo("0");
    assertThat(purchase(new BigDecimal("0.0000"), "USD").getAmount()).isEqualByComparingTo("0");
    assertThatThrownBy(() -> purchase(new BigDecimal("1.00"), "usd"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> purchase(new BigDecimal("1.00"), null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> purchase(null, "USD")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> builder().eventFingerprint("ABC").build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> builder().eventFingerprint("g".repeat(64)).build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> builder().ownerId(null).build())
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> builder().providerEventId(" ").build())
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void allowsNullSubscriptionOnlyForFailedOrIgnoredPurchases() {
    SubscriptionTransactionEntity failed =
        builder()
            .subscriptionId(null)
            .eventType(SubscriptionEventType.PURCHASE_FAILED)
            .status(SubscriptionTransactionStatus.FAILED)
            .build();
    assertThat(failed.getSubscriptionId()).isNull();

    assertThatThrownBy(() -> builder().subscriptionId(null).build())
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void internalHistoryCannotFabricateProviderEventIds() {
    SubscriptionTransactionEntity internal =
        builder()
            .eventOrigin(SubscriptionEventOrigin.INTERNAL)
            .providerEventId(null)
            .eventType(SubscriptionEventType.EXPIRED)
            .build();
    assertThat(internal.getProviderEventId()).isNull();

    assertThatThrownBy(
            () ->
                builder()
                    .eventOrigin(SubscriptionEventOrigin.INTERNAL)
                    .providerEventId("fabricated")
                    .eventType(SubscriptionEventType.EXPIRED)
                    .build())
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void historyHasNoPublicSettersOrMutationMethods() {
    assertThat(
            Arrays.stream(SubscriptionTransactionEntity.class.getMethods())
                .map(Method::getName)
                .filter(name -> name.startsWith("set") || name.startsWith("update")))
        .isEmpty();
  }

  private static SubscriptionTransactionEntity purchase(BigDecimal amount, String currency) {
    return builder().amount(amount).currency(currency).build();
  }

  private static SubscriptionTransactionEntity.SubscriptionTransactionEntityBuilder builder() {
    return SubscriptionTransactionEntity.builder()
        .ownerId(OWNER)
        .subscriptionId(SUBSCRIPTION)
        .provider(SubscriptionProvider.MOCK)
        .providerEventId("evt-1")
        .providerTransactionId("txn-1")
        .eventFingerprint(FINGERPRINT)
        .eventOrigin(SubscriptionEventOrigin.PROVIDER)
        .eventType(SubscriptionEventType.PURCHASE_SUCCEEDED)
        .status(SubscriptionTransactionStatus.APPLIED)
        .occurredAt(OCCURRED)
        .recordedAt(OCCURRED.plusSeconds(1));
  }
}
