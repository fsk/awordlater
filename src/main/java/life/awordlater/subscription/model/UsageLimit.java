package life.awordlater.subscription.model;

import java.util.OptionalLong;

public record UsageLimit(boolean unbounded, long finiteValue) {

  public UsageLimit {
    if (!unbounded && finiteValue < 0) {
      throw new IllegalArgumentException("finite limit must not be negative");
    }
    if (unbounded && finiteValue != 0) {
      throw new IllegalArgumentException("unlimited limit must not carry a finite value");
    }
  }

  public static UsageLimit unlimited() {
    return new UsageLimit(true, 0);
  }

  public static UsageLimit limited(long value) {
    return new UsageLimit(false, value);
  }

  public boolean isUnlimited() {
    return unbounded;
  }

  public boolean allows(long used, long requested) {
    requireNonNegative(used, "used");
    requireNonNegative(requested, "requested");
    if (unbounded) {
      return true;
    }
    if (requested > finiteValue) {
      return false;
    }
    return used <= finiteValue - requested;
  }

  public OptionalLong remaining(long used) {
    requireNonNegative(used, "used");
    if (unbounded) {
      return OptionalLong.empty();
    }
    if (used >= finiteValue) {
      return OptionalLong.of(0);
    }
    return OptionalLong.of(finiteValue - used);
  }

  private static void requireNonNegative(long value, String field) {
    if (value < 0) {
      throw new IllegalArgumentException(field + " must not be negative");
    }
  }
}
