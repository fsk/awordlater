package life.awordlater.shared.exception;

public final class SafeDiagnostics {

  private SafeDiagnostics() {}

  public static String exceptionType(Throwable throwable) {
    return throwable == null ? "unknown" : throwable.getClass().getName();
  }

  public static String persistenceSummary(PersistenceFailure failure) {
    if (failure == null) {
      return "kind=UNKNOWN";
    }
    return "kind="
        + failure.kind()
        + " sqlState="
        + nullToUnknown(failure.sqlState())
        + " constraint="
        + nullToUnknown(failure.constraintName())
        + " exceptionType="
        + nullToUnknown(failure.exceptionType());
  }

  public static String sanitizePath(String path) {
    if (path == null || path.isBlank()) {
      return "/";
    }
    int query = path.indexOf('?');
    String sanitized = query < 0 ? path : path.substring(0, query);
    return sanitized.length() > 128 ? sanitized.substring(0, 128) : sanitized;
  }

  private static String nullToUnknown(String value) {
    return value == null || value.isBlank() ? "unknown" : value;
  }
}
