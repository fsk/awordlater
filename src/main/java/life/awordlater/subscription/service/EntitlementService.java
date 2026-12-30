package life.awordlater.subscription.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.model.SubscriptionStatus;
import life.awordlater.subscription.repository.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EntitlementService {

  private static final List<SubscriptionStatus> OCCUPYING_STATUSES =
      List.of(SubscriptionStatus.ACTIVE, SubscriptionStatus.GRACE_PERIOD);

  private final SubscriptionRepository subscriptions;
  private final MembershipPolicy membershipPolicy;
  private final Clock clock;

  public MembershipSnapshot resolve(UUID ownerId) {
    Objects.requireNonNull(ownerId, "ownerId");
    Instant evaluatedAt = clock.instant();
    return subscriptions.findByOwnerIdAndStatusIn(ownerId, OCCUPYING_STATUSES).stream()
        .filter(subscription -> subscription.grantsPremiumAt(evaluatedAt))
        .findFirst()
        .map(membershipPolicy::premiumSnapshot)
        .orElseGet(membershipPolicy::freeSnapshot);
  }
}
