package life.awordlater.shared.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Marker;
import org.slf4j.helpers.MessageFormatter;

/**
 * Drops infrastructure log events that embed PostgreSQL rejected-row details. Application logs
 * still record SQLSTATE, constraint identifiers, and error codes.
 */
public final class RejectedValueLogFilter extends TurboFilter {

  @Override
  public FilterReply decide(
      Marker marker,
      Logger logger,
      Level level,
      String format,
      Object[] params,
      Throwable throwable) {
    if (containsRejectedValue(format) || containsRejectedValue(formatted(format, params))) {
      return FilterReply.DENY;
    }
    if (params != null) {
      for (Object param : params) {
        if (param != null && containsRejectedValue(String.valueOf(param))) {
          return FilterReply.DENY;
        }
      }
    }
    if (throwableContainsRejectedValue(throwable)) {
      return FilterReply.DENY;
    }
    return FilterReply.NEUTRAL;
  }

  static boolean containsRejectedValue(String text) {
    if (text == null || text.isBlank()) {
      return false;
    }
    String normalized = text.toLowerCase(Locale.ROOT);
    return normalized.contains("detail:")
        || normalized.contains("failing row")
        || normalized.contains("key (");
  }

  private static String formatted(String format, Object[] params) {
    if (format == null) {
      return null;
    }
    if (params == null || params.length == 0) {
      return format;
    }
    return MessageFormatter.arrayFormat(format, params).getMessage();
  }

  private static boolean throwableContainsRejectedValue(Throwable throwable) {
    Map<Throwable, Boolean> visited = new IdentityHashMap<>();
    Throwable current = throwable;
    while (current != null && visited.put(current, Boolean.TRUE) == null) {
      if (containsRejectedValue(current.getMessage())) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }
}
