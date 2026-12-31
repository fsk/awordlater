package life.awordlater.subscription.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import life.awordlater.subscription.entity.SubscriptionTransactionEntity;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.VerifiedPaymentEvent;

final class FinancialEquivalencePolicy {

  private FinancialEquivalencePolicy() {}

  static boolean equivalent(SubscriptionTransactionEntity stored, VerifiedPaymentEvent event) {
    if (!Objects.equals(stored.getProvider(), event.provider())
        || !Objects.equals(stored.getProviderTransactionId(), event.providerTransactionId())
        || stored.getEventType() != event.eventType()) {
      return false;
    }
    boolean refund =
        stored.getEventType() == SubscriptionEventType.REFUND_FULL
            || stored.getEventType() == SubscriptionEventType.REFUND_PARTIAL;
    if (refund) {
      return Objects.equals(
              stored.getOriginalProviderTransactionId(), event.originalProviderTransactionId())
          && sameOptionalIdentifier(
              stored.getProviderSubscriptionId(), event.providerSubscriptionId())
          && (event.amount() == null || amountsEqual(stored.getAmount(), event.amount()))
          && (event.currency() == null || Objects.equals(stored.getCurrency(), event.currency()));
    }
    return Objects.equals(stored.getPurchasedPlan(), event.plan())
        && Objects.equals(stored.getProviderSubscriptionId(), event.providerSubscriptionId())
        && amountsEqual(stored.getAmount(), event.amount())
        && Objects.equals(stored.getCurrency(), event.currency())
        && sameInstant(stored.getCoverageStartAt(), event.periodStart())
        && sameInstant(stored.getCoverageEndAt(), event.periodEnd());
  }

  static boolean missingMandatoryPaymentIdentity(VerifiedPaymentEvent event) {
    return switch (event.eventType()) {
      case PURCHASE_SUCCEEDED, RENEWAL_SUCCEEDED ->
          event.providerTransactionId() == null
              || event.providerSubscriptionId() == null
              || event.plan() == null
              || event.amount() == null
              || event.currency() == null
              || event.periodStart() == null
              || event.periodEnd() == null;
      case LIFETIME_ACTIVATED ->
          event.providerTransactionId() == null
              || event.providerSubscriptionId() == null
              || event.plan() == null
              || event.amount() == null
              || event.currency() == null
              || event.periodStart() == null
              || event.periodEnd() != null;
      case REFUND_FULL, REFUND_PARTIAL ->
          event.providerTransactionId() == null || event.originalProviderTransactionId() == null;
      default -> false;
    };
  }

  private static boolean sameOptionalIdentifier(String stored, String supplied) {
    return supplied == null || Objects.equals(stored, supplied);
  }

  private static boolean amountsEqual(BigDecimal left, BigDecimal right) {
    if (left == null || right == null) {
      return left == null && right == null;
    }
    return left.compareTo(right) == 0;
  }

  private static boolean sameInstant(Instant left, Instant right) {
    if (left == null || right == null) {
      return left == null && right == null;
    }
    return left.truncatedTo(ChronoUnit.MICROS).equals(right.truncatedTo(ChronoUnit.MICROS));
  }
}
