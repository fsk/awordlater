package life.awordlater.subscription.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SubscriptionMoneyTest {

  @ParameterizedTest
  @CsvSource({
    "0, 0.0000",
    "0.0000, 0.0000",
    "0.0001, 0.0001",
    "1, 1.0000",
    "1.2, 1.2000",
    "1.23000, 1.2300",
    "999999999999999.9999, 999999999999999.9999",
    "1E+2, 100.0000"
  })
  void normalizesValidAmountsWithoutRounding(String input, String expected) {
    assertThat(SubscriptionMoney.normalize(new BigDecimal(input)))
        .isEqualByComparingTo(expected)
        .extracting(BigDecimal::scale)
        .isEqualTo(4);
  }

  @Test
  void keepsNullAndZeroDistinct() {
    assertThat(SubscriptionMoney.normalize(null)).isNull();
    assertThat(SubscriptionMoney.normalize(BigDecimal.ZERO)).isEqualByComparingTo("0.0000");
    assertThat(SubscriptionMoney.canonical(null)).isNull();
    assertThat(SubscriptionMoney.canonical(new BigDecimal("10.50"))).isEqualTo("10.5");
  }

  @ParameterizedTest
  @ValueSource(strings = {"1000000000000000", "1234567890123456.0000", "1.00001", "-0.0001"})
  void rejectsOverflowScaleAndNegativeValues(String input) {
    assertThatThrownBy(() -> SubscriptionMoney.normalize(new BigDecimal(input)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
