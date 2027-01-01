package life.awordlater.ai.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import life.awordlater.ai.model.DictionaryExample;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.PartOfSpeech;
import life.awordlater.ai.model.VocabularyEntryType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MockAiProviderTest {

  private final MockAiControl control = new MockAiControl();
  private final MockAiDictionaryGenerator generator = new MockAiDictionaryGenerator(control);
  private final MockAiDictionaryValidator validator = new MockAiDictionaryValidator(control);

  @BeforeEach
  void reset() {
    control.reset();
  }

  @Test
  void generatorReturnsFixturesSpellingAndUnsupportedResults() {
    DictionaryGenerationResult abandon = generator.generate(request("abandon", "abandon", null));
    assertThat(abandon.outcome()).isEqualTo(GenerationOutcome.GENERATED);
    assertThat(abandon.meanings()).hasSize(2);
    assertThat(generator.generate(request("abondon", "abondon", null)).outcome())
        .isEqualTo(GenerationOutcome.SPELLING_SUGGESTION);
    assertThat(generator.generate(request("abondon", "abondon", "use abandon")).outcome())
        .isEqualTo(GenerationOutcome.UNSUPPORTED);
    assertThat(generator.generate(request("unknownword", "unknownword", null)).outcome())
        .isEqualTo(GenerationOutcome.UNSUPPORTED);
    DictionaryGenerationResult registered =
        DictionaryGenerationResult.generated(
            "custom",
            VocabularyEntryType.WORD,
            List.of(
                new DictionaryMeaning(
                    "özel",
                    PartOfSpeech.NOUN,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(new DictionaryExample("Custom.", "Özel.")))));
    control.register(new DictionaryKey("custom", "en", "tr"), registered);
    assertThat(generator.generate(request("custom", "custom", null))).isEqualTo(registered);
    assertThat(generator.providerName()).isEqualTo("MOCK");
  }

  @Test
  void generatorHonorsDeterministicFailureModes() {
    control.setGeneratorMode(MockAiControl.Mode.UNAVAILABLE);
    assertThat(generator.generate(request("abandon", "abandon", null)).outcome())
        .isEqualTo(GenerationOutcome.PROVIDER_ERROR);
    control.setGeneratorMode(MockAiControl.Mode.MALFORMED);
    assertThat(generator.generate(request("abandon", "abandon", null)).meanings()).isEmpty();
    control.setGeneratorMode(MockAiControl.Mode.EMPTY);
    assertThat(generator.generate(request("abandon", "abandon", null)).meanings()).isEmpty();
    control.setGeneratorMode(MockAiControl.Mode.EXCESSIVE_MEANINGS);
    assertThat(generator.generate(request("abandon", "abandon", null)).meanings()).hasSize(6);
    control.setGeneratorMode(MockAiControl.Mode.INVALID_RELATIONS);
    assertThat(
            generator
                .generate(request("abandon", "abandon", null))
                .meanings()
                .getFirst()
                .sourceSynonyms())
        .containsExactly("same");
    control.setGeneratorMode(MockAiControl.Mode.WRONG_LANGUAGE);
    assertThat(
            generator.generate(request("abandon", "abandon", null)).meanings().getFirst().meaning())
        .isEqualTo("wrong");
    control.setGeneratorMode(MockAiControl.Mode.SPELLING);
    assertThat(generator.generate(request("abandon", "abandon", null)).outcome())
        .isEqualTo(GenerationOutcome.SPELLING_SUGGESTION);
    control.setGeneratorLatency(Duration.ZERO);
    control.setGeneratorLatency(Duration.ofMillis(-1));
  }

  @Test
  void validatorSupportsApprovalCorrectionRejectionAndProviderError() {
    DictionaryValidationRequest request =
        new DictionaryValidationRequest("abandon", "en", "tr", VocabularyEntryType.WORD, List.of());
    assertThat(validator.validate(request).decision()).isEqualTo(ValidationDecision.APPROVED);
    control.reset();
    control.setValidatorMode(MockAiControl.Mode.UNAVAILABLE);
    assertThat(validator.validate(request).decision()).isEqualTo(ValidationDecision.PROVIDER_ERROR);
    control.reset();
    control.setValidatorMode(MockAiControl.Mode.FINAL_REJECTION);
    assertThat(validator.validate(request).decision()).isEqualTo(ValidationDecision.REJECTED);
    control.reset();
    control.setValidatorMode(MockAiControl.Mode.SUCCESSFUL_CORRECTION);
    assertThat(validator.validate(request).decision())
        .isEqualTo(ValidationDecision.CORRECTION_REQUIRED);
    assertThat(validator.validate(request).decision()).isEqualTo(ValidationDecision.APPROVED);
    control.reset();
    control.setValidatorMode(MockAiControl.Mode.CORRECTION_REQUIRED);
    assertThat(validator.validate(request).decision())
        .isEqualTo(ValidationDecision.CORRECTION_REQUIRED);
    assertThat(validator.validate(request).decision()).isEqualTo(ValidationDecision.REJECTED);
    control.reset();
    control.setGeneratorMode(MockAiControl.Mode.CORRECTION_REQUIRED);
    assertThat(validator.validate(request).decision())
        .isEqualTo(ValidationDecision.CORRECTION_REQUIRED);
    control.setValidatorLatency(Duration.ZERO);
    assertThat(validator.providerName()).isEqualTo("MOCK");
  }

  @Test
  void fixturesCoverMultilingualAndRegionalEntries() {
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("book", "en", "tr")).entryType())
        .isEqualTo(VocabularyEntryType.WORD);
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("give up", "en", "tr")).entryType())
        .isEqualTo(VocabularyEntryType.PHRASAL_VERB);
    assertThat(
            MockDictionaryFixtures.lookup(new DictionaryKey("break the ice", "en", "tr"))
                .entryType())
        .isEqualTo(VocabularyEntryType.IDIOM);
    assertThat(
            MockDictionaryFixtures.lookup(new DictionaryKey("as far as i know", "en", "tr"))
                .entryType())
        .isEqualTo(VocabularyEntryType.EXPRESSION);
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("ışık", "tr", "en"))).isNotNull();
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("ırmak", "tr", "en"))).isNotNull();
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("haus", "de", "tr"))).isNotNull();
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("kuća", "hr", "en"))).isNotNull();
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("мир", "ru", "fr"))).isNotNull();
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("bonjour", "fr", "es"))).isNotNull();
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("ねこ", "ja", "es"))).isNotNull();
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("كتاب", "ar", "de"))).isNotNull();
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("color", "en", "tr"))).isNotNull();
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("colour", "en-GB", "tr")))
        .isNotNull();
    assertThat(MockDictionaryFixtures.lookup(new DictionaryKey("missing", "en", "tr"))).isNull();
    assertThat(MockDictionaryFixtures.spelling(new DictionaryKey("abondon", "en", "tr"))).isTrue();
    assertThat(MockDictionaryFixtures.spelling(new DictionaryKey("abandon", "en", "tr"))).isFalse();
  }

  @Test
  void generationResultCopiesNullMeaningsAndUnavailableProvidersFailClosed() {
    DictionaryGenerationResult copied =
        new DictionaryGenerationResult(
            GenerationOutcome.GENERATED, "abandon", VocabularyEntryType.WORD, null, null);
    assertThat(copied.meanings()).isEmpty();
    assertThat(
            new UnavailableAiDictionaryGenerator()
                .generate(request("abandon", "abandon", null))
                .outcome())
        .isEqualTo(GenerationOutcome.PROVIDER_ERROR);
    assertThat(new UnavailableAiDictionaryGenerator().providerName()).isEqualTo("UNAVAILABLE");
    assertThat(
            new UnavailableAiDictionaryValidator()
                .validate(
                    new DictionaryValidationRequest(
                        "abandon", "en", "tr", VocabularyEntryType.WORD, List.of()))
                .decision())
        .isEqualTo(ValidationDecision.PROVIDER_ERROR);
    assertThat(new UnavailableAiDictionaryValidator().providerName()).isEqualTo("UNAVAILABLE");
  }

  private static DictionaryGenerationRequest request(
      String word, String normalized, String feedback) {
    return new DictionaryGenerationRequest(word, normalized, "en", "tr", feedback);
  }
}
