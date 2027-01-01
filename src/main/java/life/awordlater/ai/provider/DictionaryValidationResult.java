package life.awordlater.ai.provider;

public record DictionaryValidationResult(ValidationDecision decision, String feedback) {

  public static DictionaryValidationResult approved() {
    return new DictionaryValidationResult(ValidationDecision.APPROVED, null);
  }

  public static DictionaryValidationResult correction(String feedback) {
    return new DictionaryValidationResult(ValidationDecision.CORRECTION_REQUIRED, feedback);
  }

  public static DictionaryValidationResult rejected() {
    return new DictionaryValidationResult(ValidationDecision.REJECTED, null);
  }

  public static DictionaryValidationResult providerError() {
    return new DictionaryValidationResult(ValidationDecision.PROVIDER_ERROR, null);
  }
}
