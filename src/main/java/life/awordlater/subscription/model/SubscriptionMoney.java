package life.awordlater.subscription.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class SubscriptionMoney {

  public static final int PRECISION = 19;
  public static final int SCALE = 4;

  private SubscriptionMoney() {}

  public static BigDecimal normalize(BigDecimal amount) {
    if (amount == null) {
      return null;
    }
    if (amount.signum() < 0) {
      throw new IllegalArgumentException("amount must not be negative");
    }
    BigDecimal stripped = amount.stripTrailingZeros();
    if (stripped.scale() > SCALE) {
      throw new IllegalArgumentException("amount scale must not exceed 4");
    }
    BigDecimal normalized;
    try {
      normalized = stripped.setScale(SCALE, RoundingMode.UNNECESSARY);
    } catch (ArithmeticException exception) {
      throw new IllegalArgumentException("amount scale must not exceed 4", exception);
    }
    if (normalized.precision() > PRECISION) {
      throw new IllegalArgumentException("amount exceeds supported precision");
    }
    return normalized;
  }

  public static String canonical(BigDecimal amount) {
    BigDecimal normalized = normalize(amount);
    return normalized == null ? null : normalized.stripTrailingZeros().toPlainString();
  }
}
