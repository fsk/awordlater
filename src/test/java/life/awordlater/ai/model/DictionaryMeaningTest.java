package life.awordlater.ai.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class DictionaryMeaningTest {

  @Test
  void nullCollectionsBecomeEmptyImmutableLists() {
    DictionaryMeaning meaning =
        new DictionaryMeaning("terk etmek", PartOfSpeech.VERB, null, null, null, null, null);
    assertThat(meaning.sourceSynonyms()).isEmpty();
    assertThat(meaning.targetSynonyms()).isEmpty();
    assertThat(meaning.sourceAntonyms()).isEmpty();
    assertThat(meaning.targetAntonyms()).isEmpty();
    assertThat(meaning.examples()).isEmpty();
    assertThat(meaning.sourceSynonyms()).isUnmodifiable();
  }

  @Test
  void copiesProvidedCollections() {
    DictionaryMeaning meaning =
        new DictionaryMeaning(
            "terk etmek",
            PartOfSpeech.VERB,
            List.of("leave"),
            List.of("bırakmak"),
            List.of("retain"),
            List.of("kalmak"),
            List.of(new DictionaryExample("They left.", "Gittiler.")));
    assertThat(meaning.sourceSynonyms()).containsExactly("leave");
    assertThat(meaning.examples()).hasSize(1);
  }
}
