package life.awordlater.ai.provider;

import java.util.List;
import life.awordlater.ai.model.DictionaryExample;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.PartOfSpeech;
import life.awordlater.ai.model.VocabularyEntryType;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public class MockAiDictionaryGenerator implements AiDictionaryGenerator {

  private final MockAiControl control;

  public MockAiDictionaryGenerator(MockAiControl control) {
    this.control = control;
  }

  @Override
  public DictionaryGenerationResult generate(DictionaryGenerationRequest request) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("AI generator must not run inside a database transaction");
    }
    control.recordGenerator();
    sleep(control.generatorLatency());
    return switch (control.generatorMode()) {
      case TIMEOUT -> {
        sleep(java.time.Duration.ofSeconds(30));
        yield DictionaryGenerationResult.unavailable();
      }
      case UNAVAILABLE -> DictionaryGenerationResult.unavailable();
      case MALFORMED ->
          DictionaryGenerationResult.generated("x", VocabularyEntryType.WORD, List.of());
      case EMPTY ->
          DictionaryGenerationResult.generated(request.word(), VocabularyEntryType.WORD, List.of());
      case EXCESSIVE_MEANINGS -> excessive(request);
      case INVALID_RELATIONS -> invalidRelations(request);
      case WRONG_LANGUAGE ->
          DictionaryGenerationResult.generated(
              request.word(),
              VocabularyEntryType.WORD,
              List.of(
                  new DictionaryMeaning(
                      "wrong",
                      PartOfSpeech.NOUN,
                      List.of(),
                      List.of(),
                      List.of(),
                      List.of(),
                      List.of(new DictionaryExample("Hello.", "Hello.")))));
      case SPELLING -> DictionaryGenerationResult.spelling(request.word(), "abandon");
      default -> defaultResult(request);
    };
  }

  @Override
  public String providerName() {
    return "MOCK";
  }

  private DictionaryGenerationResult defaultResult(DictionaryGenerationRequest request) {
    DictionaryKey key =
        new DictionaryKey(
            request.normalizedWord(), request.sourceLanguage(), request.targetLanguage());
    DictionaryGenerationResult registered = control.fixture(key);
    if (registered != null) {
      return registered;
    }
    if (MockDictionaryFixtures.spelling(key) && request.correctionFeedback() == null) {
      return DictionaryGenerationResult.spelling(request.word(), "abandon");
    }
    DictionaryGenerationResult fixture = MockDictionaryFixtures.lookup(key);
    if (fixture != null) {
      return fixture;
    }
    return DictionaryGenerationResult.unsupported();
  }

  private static DictionaryGenerationResult excessive(DictionaryGenerationRequest request) {
    DictionaryMeaning meaning =
        new DictionaryMeaning(
            "anlam",
            PartOfSpeech.NOUN,
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(new DictionaryExample("Example.", "Örnek.")));
    return DictionaryGenerationResult.generated(
        request.word(),
        VocabularyEntryType.WORD,
        List.of(meaning, meaning, meaning, meaning, meaning, meaning));
  }

  private static DictionaryGenerationResult invalidRelations(DictionaryGenerationRequest request) {
    return DictionaryGenerationResult.generated(
        request.word(),
        VocabularyEntryType.WORD,
        List.of(
            new DictionaryMeaning(
                "anlam",
                PartOfSpeech.NOUN,
                List.of("same"),
                List.of(),
                List.of("same"),
                List.of(),
                List.of(new DictionaryExample("Example.", "Örnek.")))));
  }

  private static void sleep(java.time.Duration duration) {
    if (duration == null || duration.isZero() || duration.isNegative()) {
      return;
    }
    try {
      Thread.sleep(duration);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }
}
