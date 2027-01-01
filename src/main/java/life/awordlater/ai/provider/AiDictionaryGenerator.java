package life.awordlater.ai.provider;

public interface AiDictionaryGenerator {

  DictionaryGenerationResult generate(DictionaryGenerationRequest request);

  String providerName();
}
