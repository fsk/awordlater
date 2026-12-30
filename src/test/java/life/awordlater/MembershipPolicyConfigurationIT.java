package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.config.MembershipProperties;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.MembershipPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class MembershipPolicyConfigurationIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired MembershipProperties properties;
  @Autowired MembershipPolicy policy;
  @Autowired EntitlementService entitlements;
  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;

  @Test
  void bindsApprovedMembershipDefaultsWithoutChangingUsageCap() {
    assertThat(properties.freeDailyWordAdditions()).isEqualTo(10);
    assertThat(properties.freeDailyScheduledQuestions()).isEqualTo(10);
    assertThat(properties.premiumDailyAiGenerations()).isEqualTo(50);
    assertThat(properties.freeActiveDevices()).isEqualTo(1);
    assertThat(properties.premiumActiveDevices()).isEqualTo(3);
    UUID ownerId = SubscriptionPersistenceSupport.createAccount(transactions, accounts);
    var free = entitlements.resolve(ownerId);
    assertThat(free.limits().languagePairs().finiteValue()).isEqualTo(1);
    assertThat(free.limits().restrictedApplications().finiteValue()).isEqualTo(1);
    assertThat(free.limits().dailyAiGenerations().finiteValue()).isZero();
    assertThat(policy.offlineAuthorizationCap(SubscriptionPlan.LIFETIME).toDays()).isEqualTo(90);
  }
}
