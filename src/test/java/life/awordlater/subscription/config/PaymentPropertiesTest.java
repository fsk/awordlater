package life.awordlater.subscription.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class PaymentPropertiesTest {

  @Test
  void missingMockConfigurationDefaultsToDisabledWithReservationTimeout() {
    PaymentProperties properties = new PaymentProperties(null);
    assertThat(properties.mock().enabled()).isFalse();
    assertThat(properties.mock().reservationTimeout()).isEqualTo(Duration.ofMinutes(15));
  }

  @Test
  void missingReservationTimeoutDefaultsToFifteenMinutes() {
    PaymentProperties.Mock mock = new PaymentProperties.Mock(true, null);
    assertThat(mock.enabled()).isTrue();
    assertThat(mock.reservationTimeout()).isEqualTo(Duration.ofMinutes(15));
  }
}
