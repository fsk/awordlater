package life.awordlater.subscription.service;

import java.util.Arrays;
import java.util.Set;
import life.awordlater.subscription.config.PaymentProperties;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class MockPaymentAccess {

  private static final Set<String> ALLOWED_PROFILES = Set.of("local", "test");
  private static final Set<String> FORBIDDEN_PROFILES = Set.of("prod", "production", "staging");

  private final PaymentProperties paymentProperties;
  private final Environment environment;

  public MockPaymentAccess(PaymentProperties paymentProperties, Environment environment) {
    this.paymentProperties = paymentProperties;
    this.environment = environment;
  }

  public boolean mockEnabled() {
    return paymentProperties.mock().enabled();
  }

  public boolean mockSubscriptionsMayGrant() {
    return mockEnabled() && permittedEnvironment();
  }

  public boolean permittedEnvironment() {
    String[] active = environment.getActiveProfiles();
    if (active.length != 1) {
      return false;
    }
    String profile = active[0];
    if (FORBIDDEN_PROFILES.contains(profile) || !ALLOWED_PROFILES.contains(profile)) {
      return false;
    }
    return Arrays.stream(environment.getActiveProfiles()).noneMatch(FORBIDDEN_PROFILES::contains);
  }

  public void validateStartup() {
    if (!mockEnabled()) {
      return;
    }
    if (!permittedEnvironment()) {
      throw new IllegalStateException("mock payments require an exclusive local or test profile");
    }
  }
}
