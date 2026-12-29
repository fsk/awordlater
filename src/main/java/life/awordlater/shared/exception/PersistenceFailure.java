package life.awordlater.shared.exception;

public record PersistenceFailure(
    Kind kind, String sqlState, String constraintName, String exceptionType) {

  public enum Kind {
    DUPLICATE_EMAIL,
    PLAN_IDEMPOTENCY,
    UNIQUE_VIOLATION,
    FOREIGN_KEY,
    NOT_NULL,
    CHECK_VIOLATION,
    SERIALIZATION,
    DEADLOCK,
    LOCK_NOT_AVAILABLE,
    CONNECTION,
    UNKNOWN
  }

  public boolean expectedBusinessConflict() {
    return kind == Kind.DUPLICATE_EMAIL || kind == Kind.PLAN_IDEMPOTENCY;
  }
}
