package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import life.awordlater.subscription.provider.MockPaymentProvider;
import life.awordlater.subscription.service.MockPaymentAccess;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class MockPaymentProviderIsolationIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired MockPaymentAccess access;
  @Autowired org.springframework.beans.factory.ObjectProvider<MockPaymentProvider> mockProviders;

  @Test
  void defaultApplicationStartsWithMockPaymentsDisabled() {
    assertThat(access.mockEnabled()).isFalse();
    assertThat(access.mockSubscriptionsMayGrant()).isFalse();
    assertThat(mockProviders.getIfAvailable()).isNull();
  }

  @Test
  void productionProfileRejectsEnabledMockPayments() {
    assertStartupFails("prod");
  }

  @Test
  void productionAliasStagingDefaultAndConflictingProfilesRejectEnabledMockPayments() {
    assertStartupFails("production");
    assertStartupFails("staging");
    assertStartupFails();
    assertStartupFails("local", "prod");
    assertStartupFails("test", "production");
    assertStartupFails("local", "staging");
    assertStartupFails("dev");
  }

  @Test
  void localAndTestProfilesStartWhenMockPaymentsAreDisabled() {
    start("local", false).close();
    start("test", false).close();
  }

  @Test
  void mockCoverageDoesNotGrantPremiumWhenMockPaymentsAreDisabled() {
    try (ConfigurableApplicationContext context = start("test", false)) {
      assertThat(context.getBean(MockPaymentAccess.class).mockSubscriptionsMayGrant()).isFalse();
      var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
      var transactions =
          context.getBean(org.springframework.transaction.support.TransactionTemplate.class);
      var accounts = context.getBean(life.awordlater.account.repository.AccountRepository.class);
      var owner =
          life.awordlater.usage.QuotaFixtures.createAccount(
              transactions, accounts, jdbc, "UTC", true);
      assertThat(
              context
                  .getBean(life.awordlater.subscription.service.EntitlementService.class)
                  .resolve(owner.id())
                  .isPremium())
          .isFalse();
    }
  }

  @Test
  void localProfileWithMockEnabledRegistersProvider() {
    try (ConfigurableApplicationContext context = start("local", true)) {
      assertThat(context.getBean(MockPaymentProvider.class)).isNotNull();
      assertThat(context.getBean(MockPaymentAccess.class).mockSubscriptionsMayGrant()).isTrue();
    }
  }

  @Test
  void testProfileWithMockEnabledRegistersProvider() {
    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(AwordlaterApplication.class)
            .profiles("test")
            .run(
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--awordlater.payment.mock.enabled=true",
                "--server.port=0")) {
      assertThat(context.getBean(MockPaymentProvider.class)).isNotNull();
      assertThat(context.getBean(MockPaymentAccess.class).mockSubscriptionsMayGrant()).isTrue();
    }
  }

  private void assertStartupFails(String... profiles) {
    assertThatThrownBy(() -> start(profiles, true).close()).isInstanceOf(RuntimeException.class);
  }

  private ConfigurableApplicationContext start(String profile, boolean enabled) {
    return start(new String[] {profile}, enabled);
  }

  private ConfigurableApplicationContext start(String[] profiles, boolean enabled) {
    var builder = new SpringApplicationBuilder(AwordlaterApplication.class);
    if (profiles.length > 0) {
      builder.profiles(profiles);
    }
    return builder.run(
        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
        "--spring.datasource.username=" + POSTGRES.getUsername(),
        "--spring.datasource.password=" + POSTGRES.getPassword(),
        "--awordlater.payment.mock.enabled=" + enabled,
        "--server.port=0");
  }
}
