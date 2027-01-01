package life.awordlater.ai.provider;

public class UnavailableAiDictionaryGenerator implements AiDictionaryGenerator {

  @Override
  public DictionaryGenerationResult generate(DictionaryGenerationRequest request) {
    return DictionaryGenerationResult.unavailable();
  }

  @Override
  public String providerName() {
    return "UNAVAILABLE";
  }
}
