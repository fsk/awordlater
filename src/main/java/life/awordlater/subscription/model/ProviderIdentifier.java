package life.awordlater.subscription.model;

public final class ProviderIdentifier {

  public static final int MAX_LENGTH = 128;

  private ProviderIdentifier() {}

  public static String require(String value, String field) {
    String identifier = optional(value, field);
    if (identifier == null) {
      throw new IllegalArgumentException(field + " is required");
    }
    return identifier;
  }

  public static String optional(String value, String field) {
    if (value == null) {
      return null;
    }
    if (value.isEmpty()) {
      throw new IllegalArgumentException(field + " must not be empty");
    }
    if (value.isBlank()) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
    if (Character.isWhitespace(value.charAt(0))
        || Character.isWhitespace(value.charAt(value.length() - 1))) {
      throw new IllegalArgumentException(
          field + " must not contain leading or trailing whitespace");
    }
    if (value.length() > MAX_LENGTH) {
      throw new IllegalArgumentException(field + " must not exceed " + MAX_LENGTH + " characters");
    }
    return value;
  }
}
