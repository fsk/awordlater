package life.awordlater.ai.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import life.awordlater.ai.model.DictionaryExample;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.PartOfSpeech;
import life.awordlater.ai.model.VocabularyEntryType;
import life.awordlater.ai.provider.DictionaryGenerationResult;
import org.junit.jupiter.api.Test;

class AiContentValidationPolicyTest {

  private final AiContentValidationPolicy policy = new AiContentValidationPolicy();

  @Test
  void acceptsOneValidMeaningAndRejectsStructuralDefects() {
    DictionaryGenerationResult valid =
        DictionaryGenerationResult.generated(
            "abandon", VocabularyEntryType.WORD, List.of(meaning("terk etmek", List.of("leave"))));
    assertThat(policy.structurallyValid("abandon", "en", "tr", valid)).isTrue();
    assertThat(
            policy.structurallyValid(
                "abandon",
                "en",
                "tr",
                DictionaryGenerationResult.generated(
                    "abandon", VocabularyEntryType.WORD, List.of())))
        .isFalse();
    assertThat(
            policy.structurallyValid(
                "abandon",
                "en",
                "tr",
                DictionaryGenerationResult.generated(
                    "abandon",
                    VocabularyEntryType.WORD,
                    List.of(
                        meaning("a", List.of()),
                        meaning("b", List.of()),
                        meaning("c", List.of()),
                        meaning("d", List.of()),
                        meaning("e", List.of()),
                        meaning("f", List.of())))))
        .isFalse();
  }

  @Test
  void acceptsFiveMeaningsAndRejectsIdentityAndOutcomeDefects() {
    DictionaryGenerationResult five =
        DictionaryGenerationResult.generated(
            "abandon",
            VocabularyEntryType.WORD,
            List.of(
                meaning("a", List.of()),
                meaning("b", List.of()),
                meaning("c", List.of()),
                meaning("d", List.of()),
                meaning("e", List.of())));
    assertThat(policy.structurallyValid("Abandon", "en", "tr", five)).isTrue();
    assertThat(policy.structurallyValid("abandon", "en", "tr", null)).isFalse();
    assertThat(
            policy.structurallyValid(
                "abandon", "en", "tr", DictionaryGenerationResult.unavailable()))
        .isFalse();
    assertThat(
            policy.structurallyValid(
                "abandon", "en", "tr", DictionaryGenerationResult.unsupported()))
        .isFalse();
    assertThat(
            policy.structurallyValid(
                "abandon", "en", "tr", DictionaryGenerationResult.spelling("abondon", "abandon")))
        .isFalse();
    assertThat(
            policy.structurallyValid(
                "abandon",
                "en",
                "tr",
                DictionaryGenerationResult.generated(
                    " ", VocabularyEntryType.WORD, List.of(meaning("terk etmek", List.of())))))
        .isFalse();
    assertThat(
            policy.structurallyValid(
                "abandon",
                "en",
                "tr",
                DictionaryGenerationResult.generated(
                    null, VocabularyEntryType.WORD, List.of(meaning("terk etmek", List.of())))))
        .isFalse();
    assertThat(
            policy.structurallyValid(
                "abandon",
                "en",
                "tr",
                DictionaryGenerationResult.generated(
                    "book", VocabularyEntryType.WORD, List.of(meaning("kitap", List.of())))))
        .isFalse();
    assertThat(
            policy.structurallyValid(
                "abandon",
                "en",
                "tr",
                DictionaryGenerationResult.generated(
                    "abandon", null, List.of(meaning("terk etmek", List.of())))))
        .isFalse();
  }

  @Test
  void rejectsMeaningRelationAndExampleDefects() {
    assertThat(valid(meaning(null, PartOfSpeech.VERB, List.of(), example()))).isFalse();
    assertThat(valid(meaning("  ", PartOfSpeech.VERB, List.of(), example()))).isFalse();
    assertThat(valid(meaning("x".repeat(301), PartOfSpeech.VERB, List.of(), example()))).isFalse();
    assertThat(valid(meaning("terk etmek", null, List.of(), example()))).isFalse();
    assertThat(
            policy.structurallyValid(
                "abandon",
                "en",
                "tr",
                DictionaryGenerationResult.generated(
                    "abandon",
                    VocabularyEntryType.WORD,
                    List.of(
                        meaning("Terk etmek", PartOfSpeech.VERB, List.of(), example()),
                        meaning("terk etmek", PartOfSpeech.VERB, List.of(), example())))))
        .isFalse();
    assertThat(
            valid(meaning("terk etmek", PartOfSpeech.VERB, List.of("a", "b", "c", "d"), example())))
        .isFalse();
    assertThat(valid(meaning("terk etmek", PartOfSpeech.VERB, List.of(" "), example()))).isFalse();
    assertThat(valid(meaning("terk etmek", PartOfSpeech.VERB, List.of("x".repeat(151)), example())))
        .isFalse();
    assertThat(
            valid(meaning("terk etmek", PartOfSpeech.VERB, List.of("Leave", "leave"), example())))
        .isFalse();
    assertThat(
            valid(
                new DictionaryMeaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of("leave"),
                    List.of(),
                    List.of("leave"),
                    List.of(),
                    List.of(example()))))
        .isFalse();
    assertThat(
            valid(
                new DictionaryMeaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of(),
                    List.of("bırakmak"),
                    List.of(),
                    List.of("bırakmak"),
                    List.of(example()))))
        .isFalse();
    assertThat(
            valid(
                new DictionaryMeaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of())))
        .isFalse();
    assertThat(
            valid(
                new DictionaryMeaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(example(), example()))))
        .isFalse();
    assertThat(
            valid(
                meaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of(),
                    new DictionaryExample(" ", "Gittiler."))))
        .isFalse();
    assertThat(
            valid(
                meaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of(),
                    new DictionaryExample(null, "Gittiler."))))
        .isFalse();
    assertThat(
            valid(
                meaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of(),
                    new DictionaryExample("They left.", " "))))
        .isFalse();
    assertThat(
            valid(
                meaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of(),
                    new DictionaryExample("They left.", null))))
        .isFalse();
    assertThat(
            valid(
                meaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of(),
                    new DictionaryExample("x".repeat(501), "Gittiler."))))
        .isFalse();
    assertThat(
            valid(
                meaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of(),
                    new DictionaryExample("They left.", "x".repeat(501)))))
        .isFalse();
    assertThat(
            valid(
                new DictionaryMeaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of("leave", "desert", "quit"),
                    List.of("bırakmak"),
                    List.of("retain"),
                    List.of(),
                    List.of(example()))))
        .isTrue();
    assertThat(
            valid(meaning("x".repeat(300), PartOfSpeech.VERB, List.of("x".repeat(150)), example())))
        .isTrue();
    assertThat(
            valid(
                meaning(
                    "terk etmek",
                    PartOfSpeech.VERB,
                    List.of(),
                    new DictionaryExample("x".repeat(500), "y".repeat(500)))))
        .isTrue();
  }

  private boolean valid(DictionaryMeaning meaning) {
    return policy.structurallyValid(
        "abandon",
        "en",
        "tr",
        DictionaryGenerationResult.generated(
            "abandon", VocabularyEntryType.WORD, List.of(meaning)));
  }

  private static DictionaryMeaning meaning(String text, List<String> synonyms) {
    return meaning(text, PartOfSpeech.VERB, synonyms, example());
  }

  private static DictionaryMeaning meaning(
      String text, PartOfSpeech partOfSpeech, List<String> synonyms, DictionaryExample example) {
    return new DictionaryMeaning(
        text, partOfSpeech, synonyms, List.of(), List.of(), List.of(), List.of(example));
  }

  private static DictionaryExample example() {
    return new DictionaryExample("They left.", "Gittiler.");
  }
}
