package life.awordlater.subscription.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import life.awordlater.subscription.model.SubscriptionEventType;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.repository.CoveringPeriodProjection;
import life.awordlater.subscription.repository.PaymentCoverageProjection;
import life.awordlater.subscription.repository.RefundTotalProjection;
import life.awordlater.subscription.repository.SubscriptionTransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class PaidCoverageReader {

  static final Set<SubscriptionEventType> PAYMENT_EVENTS =
      EnumSet.of(
          SubscriptionEventType.PURCHASE_SUCCEEDED,
          SubscriptionEventType.LIFETIME_ACTIVATED,
          SubscriptionEventType.RENEWAL_SUCCEEDED);

  private final SubscriptionTransactionRepository transactions;

  List<PaymentCoverage> remainingCoverages(UUID subscriptionId) {
    List<PaymentCoverageProjection> payments =
        transactions.findAppliedPaymentCoverages(subscriptionId, PAYMENT_EVENTS);
    if (payments.isEmpty()) {
      return List.of();
    }
    Map<UUID, BigDecimal> refunded = refundTotals(payments);
    List<PaymentCoverage> coverages = new ArrayList<>();
    for (PaymentCoverageProjection payment : payments) {
      requireCompleteCoverage(payment);
      boolean fullyRefunded =
          payment.amount() != null
              && RefundAccountingPolicy.remaining(
                          payment.amount(), refunded.getOrDefault(payment.id(), BigDecimal.ZERO))
                      .signum()
                  <= 0;
      coverages.add(
          new PaymentCoverage(
              payment.id(),
              payment.coverageStartAt(),
              payment.coverageEndAt(),
              payment.purchasedPlan(),
              fullyRefunded));
    }
    return PaymentCoveragePolicy.remainingPeriods(coverages);
  }

  CoveringPeriodProjection coveringPeriod(UUID subscriptionId, java.time.Instant at) {
    return transactions.findCoveringPeriodAt(subscriptionId, at).orElse(null);
  }

  int fullyRefundedPaymentCount(
      UUID subscriptionId, java.time.Instant coverageStart, java.time.Instant coverageEnd) {
    List<PaymentCoverageProjection> payments =
        transactions.findAppliedPaymentCoverages(subscriptionId, PAYMENT_EVENTS);
    if (payments.isEmpty()) {
      return 0;
    }
    Map<UUID, BigDecimal> refunded = refundTotals(payments);
    int count = 0;
    for (PaymentCoverageProjection payment : payments) {
      requireCompleteCoverage(payment);
      if (!java.util.Objects.equals(payment.coverageStartAt(), coverageStart)
          || !java.util.Objects.equals(payment.coverageEndAt(), coverageEnd)) {
        continue;
      }
      boolean fullyRefunded =
          payment.amount() != null
              && RefundAccountingPolicy.remaining(
                          payment.amount(), refunded.getOrDefault(payment.id(), BigDecimal.ZERO))
                      .signum()
                  <= 0;
      if (fullyRefunded) {
        count++;
      }
    }
    return count;
  }

  private static void requireCompleteCoverage(PaymentCoverageProjection payment) {
    if (payment.coverageStartAt() == null || payment.purchasedPlan() == null) {
      throw new IllegalStateException(
          "applied payment " + payment.id() + " is missing reconstructable coverage");
    }
    if (payment.purchasedPlan() == SubscriptionPlan.LIFETIME) {
      if (payment.coverageEndAt() != null) {
        throw new IllegalStateException(
            "applied lifetime payment " + payment.id() + " must not store a coverage end");
      }
      return;
    }
    if (payment.coverageEndAt() == null
        || !payment.coverageEndAt().isAfter(payment.coverageStartAt())) {
      throw new IllegalStateException(
          "applied recurring payment " + payment.id() + " is missing a valid coverage interval");
    }
  }

  private Map<UUID, BigDecimal> refundTotals(List<PaymentCoverageProjection> payments) {
    List<UUID> ids = payments.stream().map(PaymentCoverageProjection::id).toList();
    Map<UUID, BigDecimal> totals = new HashMap<>();
    for (RefundTotalProjection total : transactions.sumAppliedRefundsByOriginalIds(ids)) {
      totals.put(
          total.originalTransactionId(),
          total.refundedAmount() == null ? BigDecimal.ZERO : total.refundedAmount());
    }
    return totals;
  }
}
