package life.awordlater.ai.provider;

public interface AiDictionaryValidator {

  DictionaryValidationResult validate(DictionaryValidationRequest request);

  String providerName();
}
