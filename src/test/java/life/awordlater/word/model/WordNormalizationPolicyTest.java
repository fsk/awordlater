package life.awordlater.word.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.text.Normalizer;
import org.junit.jupiter.api.Test;

class WordNormalizationPolicyTest {

  @Test
  void englishCaseAndWhitespaceAreEquivalent() {
    assertThat(WordNormalizationPolicy.normalize("abandon", "en"))
        .isEqualTo(WordNormalizationPolicy.normalize("Abandon", "en"));
    assertThat(WordNormalizationPolicy.normalize("  abandon  ", "en")).isEqualTo("abandon");
    assertThat(WordNormalizationPolicy.display("  Abandon  ")).isEqualTo("Abandon");
  }

  @Test
  void unicodeCanonicalEquivalenceIsNormalized() {
    String composed = "café";
    String decomposed = Normalizer.normalize(composed, Normalizer.Form.NFD);
    assertThat(composed).isNotEqualTo(decomposed);
    assertThat(WordNormalizationPolicy.normalize(composed, "fr"))
        .isEqualTo(WordNormalizationPolicy.normalize(decomposed, "fr"));
  }

  @Test
  void turkishDottedAndDotlessIStayDistinctFromEnglishLowercasing() {
    assertThat(WordNormalizationPolicy.normalize("I", "tr")).isEqualTo("ı");
    assertThat(WordNormalizationPolicy.normalize("İ", "tr")).isEqualTo("i");
    assertThat(WordNormalizationPolicy.normalize("I", "en")).isEqualTo("i");
    assertThat(WordNormalizationPolicy.normalize("ı", "tr"))
        .isNotEqualTo(WordNormalizationPolicy.normalize("i", "tr"));
  }

  @Test
  void accentsArePreservedAndNormalizationIsIdempotent() {
    assertThat(WordNormalizationPolicy.normalize("cafe", "fr"))
        .isNotEqualTo(WordNormalizationPolicy.normalize("café", "fr"));
    String once = WordNormalizationPolicy.normalize("  Straße  ", "de");
    assertThat(WordNormalizationPolicy.normalize(once, "de")).isEqualTo(once);
    assertThat(WordNormalizationPolicy.normalize("Σ", "el")).isEqualTo("σ");
  }

  @Test
  void nonBreakingWhitespaceCollapses() {
    assertThat(WordNormalizationPolicy.normalize("give\u00A0up", "en")).isEqualTo("give up");
  }

  @Test
  void sourceLanguageChangesTheNormalizedKey() {
    assertThat(WordNormalizationPolicy.normalize("I", "en"))
        .isNotEqualTo(WordNormalizationPolicy.normalize("I", "tr"));
    assertThat(WordNormalizationPolicy.normalize("Abandon", "en"))
        .isEqualTo(WordNormalizationPolicy.normalize("abandon", "en-US"));
  }
}
