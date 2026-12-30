package life.awordlater.subscription.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "awordlater.payment")
public record PaymentProperties(Mock mock) {

  public PaymentProperties {
    if (mock == null) {
      mock = new Mock(false);
    }
  }

  public record Mock(boolean enabled) {}
}
