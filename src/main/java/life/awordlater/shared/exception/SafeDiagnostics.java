package life.awordlater.shared.exception;

import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Pattern;
import org.springframework.web.servlet.HandlerMapping;

public final class SafeDiagnostics {

  public static final String UNRESOLVED_ROUTE = "UNRESOLVED_ROUTE";

  private static final Pattern UUID_SEGMENT =
      Pattern.compile(
          "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
  private static final int MAX_LENGTH = 128;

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

  public static String diagnosticPath(HttpServletRequest request) {
    if (request == null) {
      return UNRESOLVED_ROUTE;
    }
    Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
    if (pattern instanceof String template && !template.isBlank()) {
      return sanitize(template);
    }
    return UNRESOLVED_ROUTE;
  }

  public static String sanitizePath(String path) {
    if (path == null || path.isBlank()) {
      return "/";
    }
    int query = path.indexOf('?');
    String withoutQuery = query < 0 ? path : path.substring(0, query);
    String redacted = UUID_SEGMENT.matcher(withoutQuery).replaceAll("{id}");
    return sanitize(redacted);
  }

  public static String sanitize(String value) {
    if (value == null || value.isBlank()) {
      return "/";
    }
    StringBuilder cleaned = new StringBuilder(Math.min(value.length(), MAX_LENGTH));
    for (int index = 0; index < value.length() && cleaned.length() < MAX_LENGTH; index++) {
      char character = value.charAt(index);
      if (character == '\r' || character == '\n' || Character.isISOControl(character)) {
        cleaned.append('_');
      } else {
        cleaned.append(character);
      }
    }
    return cleaned.isEmpty() ? "/" : cleaned.toString();
  }

  private static String nullToUnknown(String value) {
    return value == null || value.isBlank() ? "unknown" : value;
  }
}
