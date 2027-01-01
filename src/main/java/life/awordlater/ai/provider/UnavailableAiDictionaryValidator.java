package life.awordlater.ai.provider;

public class UnavailableAiDictionaryValidator implements AiDictionaryValidator {

  @Override
  public DictionaryValidationResult validate(DictionaryValidationRequest request) {
    return DictionaryValidationResult.providerError();
  }

  @Override
  public String providerName() {
    return "UNAVAILABLE";
  }
}
