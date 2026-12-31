package life.awordlater.subscription.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import life.awordlater.subscription.model.SubscriptionPlan;

final class PaymentCoveragePolicy {

  private PaymentCoveragePolicy() {}

  static CoverageWindow remainingWindow(List<PaymentCoverage> payments, Instant at) {
    Objects.requireNonNull(payments, "payments");
    Objects.requireNonNull(at, "at");
    List<PaymentCoverage> remaining =
        payments.stream()
            .filter(payment -> !payment.fullyRefunded())
            .sorted(
                Comparator.comparing(PaymentCoverage::start)
                    .thenComparing(
                        PaymentCoverage::end, Comparator.nullsLast(Comparator.naturalOrder())))
            .toList();
    if (remaining.isEmpty()) {
      return CoverageWindow.none();
    }
    PaymentCoverage lifetime =
        remaining.stream().filter(payment -> payment.end() == null).findFirst().orElse(null);
    if (lifetime != null) {
      return new CoverageWindow(
          lifetime.plan(), lifetime.start(), null, lifetime.start(), null, null, false, null, null);
    }
    PaymentCoverage current =
        remaining.stream().filter(payment -> payment.covers(at)).findFirst().orElse(null);
    if (current != null) {
      return windowFrom(current, remaining);
    }
    PaymentCoverage next =
        remaining.stream().filter(payment -> payment.start().isAfter(at)).findFirst().orElse(null);
    if (next != null) {
      return windowFrom(next, remaining);
    }
    return CoverageWindow.none();
  }

  private static CoverageWindow windowFrom(
      PaymentCoverage origin, List<PaymentCoverage> remaining) {
    Instant contiguousEnd = origin.end();
    SubscriptionPlan pendingPlan = null;
    Instant pendingAt = null;
    PaymentCoverage cursor = origin;
    List<PaymentCoverage> later = new ArrayList<>();
    for (PaymentCoverage candidate : remaining) {
      if (candidate.start().isAfter(origin.start())
          || (candidate.start().equals(origin.start()) && candidate != origin)) {
        later.add(candidate);
      }
    }
    later.sort(Comparator.comparing(PaymentCoverage::start));
    Instant gapStart = null;
    Instant gapEnd = null;
    Instant lastEnd = contiguousEnd;
    for (PaymentCoverage candidate : later) {
      if (gapStart == null && !cursor.contiguousWith(candidate)) {
        gapStart = cursor.end();
        gapEnd = candidate.start();
      } else if (gapStart == null && pendingPlan == null && candidate.plan() != origin.plan()) {
        pendingPlan = candidate.plan();
        pendingAt = candidate.start();
      }
      lastEnd = candidate.end();
      cursor = candidate;
      if (lastEnd == null) {
        break;
      }
    }
    Instant expiresAt = gapStart == null ? contiguousEndFrom(origin, later) : lastEnd;
    return new CoverageWindow(
        origin.plan(),
        origin.start(),
        expiresAt,
        origin.start(),
        pendingPlan,
        pendingAt,
        pendingPlan != null,
        gapStart,
        gapEnd);
  }

  private static Instant contiguousEndFrom(PaymentCoverage origin, List<PaymentCoverage> later) {
    Instant end = origin.end();
    PaymentCoverage cursor = origin;
    for (PaymentCoverage candidate : later) {
      if (!cursor.contiguousWith(candidate)) {
        break;
      }
      end = candidate.end();
      cursor = candidate;
      if (end == null) {
        break;
      }
    }
    return end;
  }

  record CoverageWindow(
      SubscriptionPlan plan,
      Instant startedAt,
      Instant expiresAt,
      Instant currentPeriodStart,
      SubscriptionPlan pendingPlan,
      Instant pendingPlanEffectiveAt,
      boolean pendingPlanConfirmed,
      Instant coverageGapStartAt,
      Instant coverageGapEndAt) {

    static CoverageWindow none() {
      return new CoverageWindow(null, null, null, null, null, null, false, null, null);
    }

    boolean present() {
      return plan != null;
    }
  }
}
