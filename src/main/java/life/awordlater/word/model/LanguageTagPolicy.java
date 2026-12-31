package life.awordlater.word.model;

import java.util.IllformedLocaleException;
import java.util.Locale;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;

public final class LanguageTagPolicy {

  private LanguageTagPolicy() {}

  public static String canonicalize(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    String trimmed = raw.trim();
    if (trimmed.length() > 35) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    try {
      Locale locale = new Locale.Builder().setLanguageTag(trimmed).build();
      String canonical = locale.toLanguageTag();
      if (canonical.isBlank()
          || "und".equalsIgnoreCase(canonical)
          || locale.getLanguage().isBlank()
          || isPrivateUseOnly(locale)) {
        throw new BusinessException(ErrorCode.VALIDATION_ERROR);
      }
      return canonical;
    } catch (IllformedLocaleException exception) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
  }

  private static boolean isPrivateUseOnly(Locale locale) {
    return locale.getLanguage().equals("x")
        || (locale.getLanguage().isBlank() && !locale.getExtensionKeys().isEmpty());
  }
}
