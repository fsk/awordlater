package life.awordlater.subscription.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.model.SubscriptionProvider;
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
  private final Clock clock;

  public MembershipSnapshot resolve(UUID ownerId) {
    Objects.requireNonNull(ownerId, "ownerId");
    Instant evaluatedAt = clock.instant();
    return subscriptions
        .findOccupyingByOwnerId(ownerId)
        .filter(subscription -> grantsInThisEnvironment(subscription.getProvider()))
        .filter(subscription -> subscription.grantsPremiumAt(evaluatedAt))
        .map(subscription -> membershipPolicy.premiumSnapshot(subscription, evaluatedAt))
        .orElseGet(membershipPolicy::freeSnapshot);
  }

  private boolean grantsInThisEnvironment(SubscriptionProvider provider) {
    return provider != SubscriptionProvider.MOCK || mockPaymentAccess.mockSubscriptionsMayGrant();
  }
}
