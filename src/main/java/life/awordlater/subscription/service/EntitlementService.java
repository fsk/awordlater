package life.awordlater.subscription.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.repository.CoveringPeriodProjection;
import life.awordlater.subscription.repository.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EntitlementService {

  private final SubscriptionRepository subscriptions;
  private final MembershipPolicy membershipPolicy;
  private final MockPaymentAccess mockPaymentAccess;
  private final PaidCoverageReader paidCoverage;
  private final Clock clock;

  public MembershipSnapshot resolve(UUID ownerId) {
    Objects.requireNonNull(ownerId, "ownerId");
    return resolve(ownerId, clock.instant());
  }

  public MembershipSnapshot resolve(UUID ownerId, Instant evaluatedAt) {
    Objects.requireNonNull(ownerId, "ownerId");
    Objects.requireNonNull(evaluatedAt, "evaluatedAt");
    return subscriptions
        .findOccupyingByOwnerId(ownerId)
        .filter(subscription -> grantsInThisEnvironment(subscription.getProvider()))
        .flatMap(
            subscription -> {
              CoveringPeriodProjection covering =
                  paidCoverage.coveringPeriod(subscription.getId(), evaluatedAt);
              if (covering != null) {
                return java.util.Optional.of(
                    membershipPolicy.premiumSnapshot(
                        subscription,
                        evaluatedAt,
                        SubscriptionPlan.valueOf(covering.getPlan()),
                        covering.getCoverageEndAt()));
              }
              if (subscription.grantsGraceAt(evaluatedAt)) {
                return java.util.Optional.of(
                    membershipPolicy.premiumSnapshot(
                        subscription,
                        evaluatedAt,
                        subscription.effectivePlanAt(evaluatedAt),
                        subscription.getGracePeriodUntil()));
              }
              return java.util.Optional.empty();
            })
        .orElseGet(membershipPolicy::freeSnapshot);
  }

  private boolean grantsInThisEnvironment(SubscriptionProvider provider) {
    return provider != SubscriptionProvider.MOCK || mockPaymentAccess.mockSubscriptionsMayGrant();
  }
}
