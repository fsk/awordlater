package life.awordlater.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.repository.CoveringPeriodProjection;
import life.awordlater.subscription.repository.PaymentCoverageProjection;
import life.awordlater.subscription.repository.RefundTotalProjection;
import life.awordlater.subscription.repository.SubscriptionTransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PaidCoverageReaderTest {

  private static final UUID SUBSCRIPTION = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final UUID JANUARY = UUID.fromString("33333333-3333-3333-3333-333333333333");
  private static final UUID FEBRUARY = UUID.fromString("44444444-4444-4444-4444-444444444444");
  private static final Instant JAN = Instant.parse("2026-01-01T00:00:00Z");
  private static final Instant FEB = Instant.parse("2026-02-01T00:00:00Z");
  private static final Instant MAR = Instant.parse("2026-03-01T00:00:00Z");

  @Mock SubscriptionTransactionRepository transactions;

  private PaidCoverageReader reader;

  @BeforeEach
  void setUp() {
    reader = new PaidCoverageReader(transactions);
  }

  @Test
  void remainingCoveragesKeepUnrefundedPeriodsAndDropFullyRefundedOnes() {
    when(transactions.findAppliedPaymentCoverages(eq(SUBSCRIPTION), any()))
        .thenReturn(
            List.of(
                payment(JANUARY, JAN, FEB, new BigDecimal("9.9900")),
                payment(FEBRUARY, FEB, MAR, new BigDecimal("9.9900"))));
    when(transactions.sumAppliedRefundsByOriginalIds(any()))
        .thenReturn(List.of(new RefundTotalProjection(FEBRUARY, new BigDecimal("9.9900"))));

    List<PaymentCoverage> remaining = reader.remainingCoverages(SUBSCRIPTION);

    assertThat(remaining).hasSize(1);
    assertThat(remaining.getFirst().start()).isEqualTo(JAN);
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-01-15T00:00:00Z")))
        .isTrue();
    assertThat(PaymentCoveragePolicy.covers(remaining, Instant.parse("2026-02-15T00:00:00Z")))
        .isFalse();
  }

  @Test
  void remainingCoveragesRejectMissingCoverageInsteadOfInventingDates() {
    when(transactions.findAppliedPaymentCoverages(eq(SUBSCRIPTION), any()))
        .thenReturn(
            List.of(
                new PaymentCoverageProjection(
                    JANUARY, null, FEB, SubscriptionPlan.MONTHLY, new BigDecimal("9.9900"))));
    when(transactions.sumAppliedRefundsByOriginalIds(any())).thenReturn(List.of());

    assertThatThrownBy(() -> reader.remainingCoverages(SUBSCRIPTION))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("missing reconstructable coverage");
  }

  @Test
  void remainingCoveragesRejectLifetimeRowsThatStoreAnEnd() {
    when(transactions.findAppliedPaymentCoverages(eq(SUBSCRIPTION), any()))
        .thenReturn(
            List.of(
                new PaymentCoverageProjection(
                    JANUARY, JAN, FEB, SubscriptionPlan.LIFETIME, new BigDecimal("199.9900"))));
    when(transactions.sumAppliedRefundsByOriginalIds(any())).thenReturn(List.of());

    assertThatThrownBy(() -> reader.remainingCoverages(SUBSCRIPTION))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("must not store a coverage end");
  }

  @Test
  void fullyRefundedPaymentCountIgnoresPartialRefundsAndOtherPeriods() {
    when(transactions.findAppliedPaymentCoveragesForPeriod(
            eq(SUBSCRIPTION), any(), eq(FEB), eq(MAR)))
        .thenReturn(List.of(payment(FEBRUARY, FEB, MAR, new BigDecimal("9.9900"))));
    when(transactions.findAppliedPaymentCoveragesForPeriod(
            eq(SUBSCRIPTION), any(), eq(JAN), eq(FEB)))
        .thenReturn(List.of(payment(JANUARY, JAN, FEB, new BigDecimal("9.9900"))));
    when(transactions.sumAppliedRefundsByOriginalIds(any()))
        .thenReturn(
            List.of(
                new RefundTotalProjection(JANUARY, new BigDecimal("1.0000")),
                new RefundTotalProjection(FEBRUARY, new BigDecimal("9.9900"))));

    assertThat(reader.fullyRefundedPaymentCount(SUBSCRIPTION, FEB, MAR)).isEqualTo(1);
    assertThat(reader.fullyRefundedPaymentCount(SUBSCRIPTION, JAN, FEB)).isZero();
  }

  @Test
  void coveringPeriodReturnsTheRepositoryMatch() {
    CoveringPeriodProjection covering =
        new CoveringPeriodProjection() {
          @Override
          public String getPlan() {
            return "MONTHLY";
          }

          @Override
          public Instant getCoverageStartAt() {
            return JAN;
          }

          @Override
          public Instant getCoverageEndAt() {
            return FEB;
          }
        };
    when(transactions.findCoveringPeriodAt(SUBSCRIPTION, JAN)).thenReturn(Optional.of(covering));

    assertThat(reader.coveringPeriod(SUBSCRIPTION, JAN)).isSameAs(covering);
    when(transactions.findCoveringPeriodAt(SUBSCRIPTION, FEB)).thenReturn(Optional.empty());
    assertThat(reader.coveringPeriod(SUBSCRIPTION, FEB)).isNull();
  }

  private static PaymentCoverageProjection payment(
      UUID id, Instant start, Instant end, BigDecimal amount) {
    return new PaymentCoverageProjection(id, start, end, SubscriptionPlan.MONTHLY, amount);
  }
}
