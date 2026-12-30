package life.awordlater.subscription.service;

import java.math.BigDecimal;
import java.util.Objects;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.model.SubscriptionMoney;

final class RefundAccountingPolicy {

  private RefundAccountingPolicy() {}

  static BigDecimal remaining(BigDecimal originalAmount, BigDecimal alreadyRefunded) {
    requirePositive(originalAmount);
    BigDecimal refunded = alreadyRefunded == null ? BigDecimal.ZERO : alreadyRefunded;
    if (refunded.signum() < 0) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    BigDecimal remaining = originalAmount.subtract(refunded);
    if (remaining.signum() < 0) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    return SubscriptionMoney.normalize(remaining);
  }

  static void requireCurrency(String originalCurrency, String suppliedCurrency) {
    if (originalCurrency == null || originalCurrency.isBlank()) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    if (suppliedCurrency != null && !originalCurrency.equals(suppliedCurrency)) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
  }

  static BigDecimal requirePartialAmount(BigDecimal amount) {
    if (amount == null || amount.signum() <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    return SubscriptionMoney.normalize(amount);
  }

  static BigDecimal resolveFullRefundAmount(BigDecimal remaining, BigDecimal suppliedAmount) {
    requirePositive(remaining);
    if (suppliedAmount == null) {
      return remaining;
    }
    BigDecimal normalized = SubscriptionMoney.normalize(suppliedAmount);
    if (normalized.compareTo(remaining) != 0) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    return remaining;
  }

  static boolean reachesFullRefund(
      BigDecimal alreadyRefunded, BigDecimal additional, BigDecimal originalAmount) {
    Objects.requireNonNull(additional, "additional");
    requirePositive(originalAmount);
    BigDecimal already = alreadyRefunded == null ? BigDecimal.ZERO : alreadyRefunded;
    int comparison = already.add(additional).compareTo(originalAmount);
    if (comparison > 0) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
    return comparison == 0;
  }

  private static void requirePositive(BigDecimal amount) {
    if (amount == null || amount.signum() <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REFUND);
    }
  }
}
