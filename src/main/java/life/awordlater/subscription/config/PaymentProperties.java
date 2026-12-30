package life.awordlater.subscription.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "awordlater.payment")
public record PaymentProperties(Mock mock) {

  public PaymentProperties {
    if (mock == null) {
      mock = new Mock(false, Duration.ofMinutes(15));
    }
  }

  public record Mock(boolean enabled, Duration reservationTimeout) {
    public Mock {
      if (reservationTimeout == null) {
        reservationTimeout = Duration.ofMinutes(15);
      }
    }
  }
}
