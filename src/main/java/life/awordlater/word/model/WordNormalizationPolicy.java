package life.awordlater.word.model;

import java.text.Normalizer;
import java.util.Locale;

public final class WordNormalizationPolicy {

  private WordNormalizationPolicy() {}

  public static String normalize(String word, String sourceLanguage) {
    String canonical = Normalizer.normalize(word, Normalizer.Form.NFC).strip();
    String collapsed = collapseWhitespace(canonical);
    Locale locale = Locale.forLanguageTag(sourceLanguage);
    if (locale.getLanguage().isBlank()) {
      locale = Locale.ROOT;
    }
    return collapsed.toLowerCase(locale);
  }

  public static String display(String word) {
    return Normalizer.normalize(word, Normalizer.Form.NFC).strip();
  }

  private static String collapseWhitespace(String value) {
    StringBuilder builder = new StringBuilder(value.length());
    boolean previousWhitespace = false;
    for (int index = 0; index < value.length(); ) {
      int codePoint = value.codePointAt(index);
      index += Character.charCount(codePoint);
      if (Character.isWhitespace(codePoint) || codePoint == 0x00A0 || codePoint == 0x2007) {
        if (!previousWhitespace) {
          builder.append(' ');
          previousWhitespace = true;
        }
      } else {
        builder.appendCodePoint(codePoint);
        previousWhitespace = false;
      }
    }
    return builder.toString();
  }
}
