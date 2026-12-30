package life.awordlater.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import life.awordlater.subscription.config.PaymentProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class MockPaymentAccessTest {

  @Test
  void mockIsDisabledByDefaultAndUnavailableWithoutPermittedProfile() {
    MockPaymentAccess disabled = access(false);
    assertThat(disabled.mockEnabled()).isFalse();
    assertThat(disabled.mockSubscriptionsMayGrant()).isFalse();
    disabled.validateStartup();

    MockPaymentAccess defaultEnabled = access(true);
    assertThat(defaultEnabled.permittedEnvironment()).isFalse();
    assertThatThrownBy(defaultEnabled::validateStartup).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void exclusiveLocalAndTestProfilesMayEnableMockPayments() {
    assertThat(access(true, "local").mockSubscriptionsMayGrant()).isTrue();
    assertThat(access(true, "test").mockSubscriptionsMayGrant()).isTrue();
    access(true, "local").validateStartup();
    access(true, "test").validateStartup();
    assertThat(access(false, "local").mockSubscriptionsMayGrant()).isFalse();
    assertThat(access(false, "test").mockSubscriptionsMayGrant()).isFalse();
  }

  @Test
  void forbiddenUnknownAndConflictingProfilesFailClosed() {
    for (String profile : new String[] {"prod", "production", "staging", "dev"}) {
      MockPaymentAccess access = access(true, profile);
      assertThat(access.mockSubscriptionsMayGrant()).isFalse();
      assertThatThrownBy(access::validateStartup).isInstanceOf(IllegalStateException.class);
    }
    MockPaymentAccess localProd = access(true, "local", "prod");
    assertThat(localProd.permittedEnvironment()).isFalse();
    assertThatThrownBy(localProd::validateStartup).isInstanceOf(IllegalStateException.class);
    MockPaymentAccess testProduction = access(true, "test", "production");
    assertThatThrownBy(testProduction::validateStartup).isInstanceOf(IllegalStateException.class);
    MockPaymentAccess localStaging = access(true, "local", "staging");
    assertThatThrownBy(localStaging::validateStartup).isInstanceOf(IllegalStateException.class);
  }

  private static MockPaymentAccess access(boolean enabled, String... profiles) {
    MockEnvironment environment = new MockEnvironment();
    if (profiles.length > 0) {
      environment.setActiveProfiles(profiles);
    }
    return new MockPaymentAccess(
        new PaymentProperties(
            new PaymentProperties.Mock(enabled, java.time.Duration.ofMinutes(15))),
        environment);
  }
}
