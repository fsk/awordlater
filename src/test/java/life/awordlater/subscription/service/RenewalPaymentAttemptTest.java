package life.awordlater.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class RenewalPaymentAttemptTest {

  private static final Instant PERIOD_END = Instant.parse("2026-03-01T12:00:00Z");

  @Test
  void retriesOfTheSameRefundGenerationReuseIdentity() {
    String first = RenewalPaymentAttempt.identity("ps-1", PERIOD_END, 0);
    String retry = RenewalPaymentAttempt.identity("ps-1", PERIOD_END, 0);

    assertThat(RenewalPaymentAttempt.sameAttempt(first, retry)).isTrue();
    assertThat(first).isEqualTo(retry);
  }

  @Test
  void repurchaseAfterAFullRefundUsesADistinctIdentity() {
    String original = RenewalPaymentAttempt.identity("ps-1", PERIOD_END, 0);
    String repurchase = RenewalPaymentAttempt.identity("ps-1", PERIOD_END, 1);

    assertThat(repurchase).isNotEqualTo(original);
    assertThat(RenewalPaymentAttempt.identity("ps-1", PERIOD_END, 1)).isEqualTo(repurchase);
  }

  @Test
  void rejectsNegativeRefundGeneration() {
    assertThatThrownBy(() -> RenewalPaymentAttempt.identity("ps-1", PERIOD_END, -1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void distinctSubscriptionsPeriodsAndOpenEndedAttemptsStayDistinct() {
    String monthly = RenewalPaymentAttempt.identity("ps-1", PERIOD_END, 0);
    String otherSubscription = RenewalPaymentAttempt.identity("ps-2", PERIOD_END, 0);
    String laterPeriod =
        RenewalPaymentAttempt.identity("ps-1", Instant.parse("2026-04-01T12:00:00Z"), 0);
    String openEnded = RenewalPaymentAttempt.identity("ps-1", null, 0);

    assertThat(RenewalPaymentAttempt.sameAttempt(monthly, otherSubscription)).isFalse();
    assertThat(otherSubscription).isNotEqualTo(monthly);
    assertThat(laterPeriod).isNotEqualTo(monthly);
    assertThat(openEnded).isEqualTo(RenewalPaymentAttempt.identity("ps-1", null, 0));
    assertThat(openEnded).isNotEqualTo(monthly);
    assertThat(monthly).startsWith("ra-");
  }

  @Test
  void commandIdentityIsStableAndDistinctFromPaymentAttemptIdentity() {
    String command = RenewalPaymentAttempt.commandIdentity("ps-1", PERIOD_END, 0);
    String retry = RenewalPaymentAttempt.commandIdentity("ps-1", PERIOD_END, 0);
    String attempt = RenewalPaymentAttempt.identity("ps-1", PERIOD_END, 0);

    assertThat(command).isEqualTo(retry);
    assertThat(command).startsWith("rc-");
    assertThat(command).isNotEqualTo(attempt);
  }
}
