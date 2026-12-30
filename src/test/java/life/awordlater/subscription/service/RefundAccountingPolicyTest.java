package life.awordlater.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import org.junit.jupiter.api.Test;

class RefundAccountingPolicyTest {

  @Test
  void remainingUsesDecimalComparisonAndRejectsOverRefunds() {
    assertThat(
            RefundAccountingPolicy.remaining(new BigDecimal("10.0000"), new BigDecimal("4.0000")))
        .isEqualByComparingTo("6.0000");
    assertThatThrownBy(
            () ->
                RefundAccountingPolicy.remaining(
                    new BigDecimal("10.0000"), new BigDecimal("10.0001")))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.INVALID_REFUND);
  }

  @Test
  void cumulativeEqualityIsAFullRefundAndExcessIsRejected() {
    assertThat(
            RefundAccountingPolicy.reachesFullRefund(
                new BigDecimal("4.0000"), new BigDecimal("6.0000"), new BigDecimal("10.0000")))
        .isTrue();
    assertThat(
            RefundAccountingPolicy.reachesFullRefund(
                new BigDecimal("4.0000"), new BigDecimal("5.0000"), new BigDecimal("10.0000")))
        .isFalse();
    assertThatThrownBy(
            () ->
                RefundAccountingPolicy.reachesFullRefund(
                    new BigDecimal("4.0000"), new BigDecimal("7.0000"), new BigDecimal("10.0000")))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  void explicitFullRefundMustMatchRemainingBalanceAndCurrency() {
    assertThat(
            RefundAccountingPolicy.resolveFullRefundAmount(
                new BigDecimal("6.0000"), new BigDecimal("6.0000")))
        .isEqualByComparingTo("6.0000");
    assertThat(RefundAccountingPolicy.resolveFullRefundAmount(new BigDecimal("6.0000"), null))
        .isEqualByComparingTo("6.0000");
    assertThatThrownBy(
            () ->
                RefundAccountingPolicy.resolveFullRefundAmount(
                    new BigDecimal("6.0000"), new BigDecimal("5.0000")))
        .isInstanceOf(BusinessException.class);
    RefundAccountingPolicy.requireCurrency("EUR", null);
    assertThatThrownBy(() -> RefundAccountingPolicy.requireCurrency("EUR", "USD"))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(() -> RefundAccountingPolicy.requirePartialAmount(BigDecimal.ZERO))
        .isInstanceOf(BusinessException.class);
    assertThat(RefundAccountingPolicy.requirePartialAmount(new BigDecimal("1.2")))
        .isEqualByComparingTo("1.2000");
    assertThat(
            RefundAccountingPolicy.remaining(new BigDecimal("10.0000"), new BigDecimal("10.0000")))
        .isEqualByComparingTo("0.0000");
    assertThatThrownBy(
            () ->
                RefundAccountingPolicy.reachesFullRefund(
                    new BigDecimal("4.0000"), null, new BigDecimal("10.0000")))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () ->
                RefundAccountingPolicy.reachesFullRefund(
                    BigDecimal.ZERO, new BigDecimal("1.0000"), null))
        .isInstanceOf(BusinessException.class)
        .extracting(ex -> ((BusinessException) ex).errorCode())
        .isEqualTo(ErrorCode.INVALID_REFUND);
  }

  @Test
  void rejectsMissingOriginalAmountsAndNegativeAccumulators() {
    assertThat(RefundAccountingPolicy.remaining(new BigDecimal("10.0000"), null))
        .isEqualByComparingTo("10.0000");
    assertThatThrownBy(() -> RefundAccountingPolicy.remaining(null, BigDecimal.ZERO))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(
            () -> RefundAccountingPolicy.remaining(new BigDecimal("10.0000"), new BigDecimal("-1")))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(() -> RefundAccountingPolicy.requireCurrency(null, "USD"))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(() -> RefundAccountingPolicy.requireCurrency("  ", "USD"))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(() -> RefundAccountingPolicy.requirePartialAmount(null))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(() -> RefundAccountingPolicy.resolveFullRefundAmount(BigDecimal.ZERO, null))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(
            () ->
                RefundAccountingPolicy.reachesFullRefund(
                    null, new BigDecimal("1.0000"), BigDecimal.ZERO))
        .isInstanceOf(BusinessException.class);
    assertThat(
            RefundAccountingPolicy.reachesFullRefund(
                null, new BigDecimal("10.0000"), new BigDecimal("10.0000")))
        .isTrue();
  }
}
