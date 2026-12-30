package life.awordlater.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.subscription.config.MembershipProperties;
import life.awordlater.subscription.config.PaymentProperties;
import life.awordlater.subscription.entity.SubscriptionEntity;
import life.awordlater.subscription.model.Feature;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.model.SubscriptionProvider;
import life.awordlater.subscription.model.SubscriptionStatus;
import life.awordlater.subscription.repository.SubscriptionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;

@ExtendWith(MockitoExtension.class)
class EntitlementServiceTest {

  private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final Instant START = Instant.parse("2026-01-01T12:00:00Z");
  private static final Instant MONTH_END = Instant.parse("2026-02-01T12:00:00Z");
  private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");

  @Mock SubscriptionRepository subscriptions;

  private EntitlementService service;
  private MembershipPolicy policy;

  @BeforeEach
  void setUp() {
    policy = new MembershipPolicy(approvedProperties());
    service =
        new EntitlementService(
            subscriptions, policy, mockAccess(true, "test"), Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void resolvesFreeWhenNoOccupyingGrantExists() {
    when(subscriptions.findOccupyingByOwnerId(OWNER)).thenReturn(Optional.empty());

    MembershipSnapshot snapshot = service.resolve(OWNER);

    assertThat(snapshot.isPremium()).isFalse();
    assertThat(snapshot.hasFeature(Feature.AI_WORD_COMPLETION)).isFalse();
    verify(subscriptions, times(1)).findOccupyingByOwnerId(OWNER);
  }

  @Test
  void resolvesPremiumFromEffectiveMonthlyGrant() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    when(subscriptions.findOccupyingByOwnerId(OWNER)).thenReturn(Optional.of(monthly));

    MembershipSnapshot snapshot = service.resolve(OWNER);

    assertThat(snapshot.isPremium()).isTrue();
    assertThat(snapshot.plan()).isEqualTo(monthly.getPlan());
    assertThat(snapshot.validUntil()).isEqualTo(MONTH_END);
    assertThat(snapshot.limits().dailyAiGenerations().finiteValue()).isEqualTo(50);
  }

  @Test
  void ignoresStaleActiveGrantPastExpiry() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    when(subscriptions.findOccupyingByOwnerId(OWNER)).thenReturn(Optional.of(monthly));
    EntitlementService expiredClock =
        new EntitlementService(
            subscriptions,
            policy,
            mockAccess(true, "test"),
            Clock.fixed(MONTH_END, ZoneOffset.UTC));

    assertThat(expiredClock.resolve(OWNER).isPremium()).isFalse();
    assertThat(monthly.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
  }

  @Test
  void failsClosedForMockGrantsOutsidePermittedEnvironments() {
    SubscriptionEntity monthly =
        SubscriptionEntity.monthly(OWNER, SubscriptionProvider.MOCK, "sub-m", START, MONTH_END);
    when(subscriptions.findOccupyingByOwnerId(OWNER)).thenReturn(Optional.of(monthly));
    EntitlementService production =
        new EntitlementService(
            subscriptions, policy, mockAccess(true, "prod"), Clock.fixed(NOW, ZoneOffset.UTC));

    assertThat(production.resolve(OWNER).isPremium()).isFalse();
  }

  static MembershipProperties approvedProperties() {
    return new MembershipProperties(
        10, 10, 50, 1, 3, 1, 1, 3, 10, List.of(10), List.of(5, 10, 15, 20, 30), 7, 30, 90);
  }

  static MockPaymentAccess mockAccess(boolean enabled, String profile) {
    MockEnvironment environment = new MockEnvironment();
    environment.setActiveProfiles(profile);
    return new MockPaymentAccess(
        new PaymentProperties(
            new PaymentProperties.Mock(enabled, java.time.Duration.ofMinutes(15))),
        environment);
  }
}
