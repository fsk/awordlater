package life.awordlater.subscription.config;

import life.awordlater.subscription.service.MockPaymentAccess;
import org.springframework.stereotype.Component;

@Component
class MockPaymentEnvironmentGuard {

  MockPaymentEnvironmentGuard(MockPaymentAccess access) {
    access.validateStartup();
  }
}
