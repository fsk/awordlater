package life.awordlater.subscription.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import life.awordlater.subscription.model.SubscriptionPlan;

final class PaymentCoveragePolicy {

  private PaymentCoveragePolicy() {}

  static List<PaymentCoverage> remainingPeriods(List<PaymentCoverage> payments) {
    Objects.requireNonNull(payments, "payments");
    return payments.stream()
        .filter(payment -> !payment.fullyRefunded())
        .sorted(
            Comparator.comparing(PaymentCoverage::start)
                .thenComparing(
                    PaymentCoverage::end, Comparator.nullsLast(Comparator.naturalOrder())))
        .toList();
  }

  static boolean covers(List<PaymentCoverage> remaining, Instant at) {
    Objects.requireNonNull(remaining, "remaining");
    Objects.requireNonNull(at, "at");
    return remaining.stream().anyMatch(payment -> payment.covers(at));
  }

  static PaymentCoverage covering(List<PaymentCoverage> remaining, Instant at) {
    Objects.requireNonNull(remaining, "remaining");
    Objects.requireNonNull(at, "at");
    return remaining.stream().filter(payment -> payment.covers(at)).findFirst().orElse(null);
  }

  static boolean hasUnendedCoverage(List<PaymentCoverage> remaining, Instant at) {
    Objects.requireNonNull(remaining, "remaining");
    Objects.requireNonNull(at, "at");
    return remaining.stream()
        .anyMatch(payment -> payment.end() == null || payment.end().isAfter(at));
  }

  static CoverageEnvelope envelope(List<PaymentCoverage> payments, Instant at) {
    List<PaymentCoverage> remaining = remainingPeriods(payments);
    if (remaining.isEmpty()) {
      return CoverageEnvelope.none();
    }
    PaymentCoverage lifetime =
        remaining.stream().filter(payment -> payment.end() == null).findFirst().orElse(null);
    if (lifetime != null) {
      return new CoverageEnvelope(
          lifetime.plan(), lifetime.start(), null, lifetime.start(), null, null, false);
    }
    PaymentCoverage current = covering(remaining, at);
    PaymentCoverage origin =
        current != null
            ? current
            : remaining.stream()
                .filter(payment -> payment.start().isAfter(at))
                .findFirst()
                .orElse(remaining.getLast());
    Instant lastEnd = origin.end();
    SubscriptionPlan pendingPlan = null;
    Instant pendingAt = null;
    PaymentCoverage cursor = origin;
    List<PaymentCoverage> later = laterThan(origin, remaining);
    for (PaymentCoverage candidate : later) {
      if (pendingPlan == null
          && cursor.contiguousWith(candidate)
          && candidate.plan() != origin.plan()) {
        pendingPlan = candidate.plan();
        pendingAt = candidate.start();
      }
      lastEnd = candidate.end();
      cursor = candidate;
      if (lastEnd == null) {
        break;
      }
    }
    Instant startedAt = remaining.getFirst().start();
    Instant currentPeriodStart = origin.start();
    return new CoverageEnvelope(
        origin.plan(),
        startedAt,
        lastEnd,
        currentPeriodStart,
        pendingPlan,
        pendingAt,
        pendingPlan != null);
  }

  private static List<PaymentCoverage> laterThan(
      PaymentCoverage origin, List<PaymentCoverage> remaining) {
    List<PaymentCoverage> later = new ArrayList<>();
    for (PaymentCoverage candidate : remaining) {
      if (candidate.start().isAfter(origin.start())
          || (candidate.start().equals(origin.start()) && candidate != origin)) {
        later.add(candidate);
      }
    }
    later.sort(Comparator.comparing(PaymentCoverage::start));
    return later;
  }

  record CoverageEnvelope(
      SubscriptionPlan plan,
      Instant startedAt,
      Instant expiresAt,
      Instant currentPeriodStart,
      SubscriptionPlan pendingPlan,
      Instant pendingPlanEffectiveAt,
      boolean pendingPlanConfirmed) {

    static CoverageEnvelope none() {
      return new CoverageEnvelope(null, null, null, null, null, null, false);
    }

    boolean present() {
      return plan != null;
    }
  }
}
