package life.awordlater.ai.provider;

import java.util.List;
import life.awordlater.ai.model.DictionaryExample;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.PartOfSpeech;
import life.awordlater.ai.model.VocabularyEntryType;

final class MockDictionaryFixtures {

  private MockDictionaryFixtures() {}

  static DictionaryGenerationResult lookup(DictionaryKey key) {
    String id = key.normalizedWord() + "|" + key.sourceLanguage() + "|" + key.targetLanguage();
    return switch (id) {
      case "abandon|en|tr" -> abandonTr();
      case "book|en|tr" -> bookTr();
      case "give up|en|tr" ->
          phrase(
              "give up",
              VocabularyEntryType.PHRASAL_VERB,
              "vazgeçmek",
              PartOfSpeech.VERB,
              "Don't give up now.",
              "Şimdi vazgeçme.");
      case "break the ice|en|tr" ->
          phrase(
              "break the ice",
              VocabularyEntryType.IDIOM,
              "ortamı yumuşatmak",
              PartOfSpeech.OTHER,
              "She told a joke to break the ice.",
              "Ortamı yumuşatmak için bir şaka yaptı.");
      case "as far as i know|en|tr" ->
          phrase(
              "as far as I know",
              VocabularyEntryType.EXPRESSION,
              "bildiğim kadarıyla",
              PartOfSpeech.OTHER,
              "As far as I know, the train is late.",
              "Bildiğim kadarıyla tren gecikti.");
      case "ışık|tr|en" ->
          phrase(
              "ışık",
              VocabularyEntryType.WORD,
              "light",
              PartOfSpeech.NOUN,
              "Işık yandı.",
              "The light turned on.");
      case "ırmak|tr|en" ->
          phrase(
              "ırmak",
              VocabularyEntryType.WORD,
              "river",
              PartOfSpeech.NOUN,
              "Irmak taştı.",
              "The river overflowed.");
      case "haus|de|tr" ->
          phrase(
              "Haus",
              VocabularyEntryType.WORD,
              "ev",
              PartOfSpeech.NOUN,
              "Das Haus ist groß.",
              "Ev büyük.");
      case "kuća|hr|en" ->
          phrase(
              "kuća",
              VocabularyEntryType.WORD,
              "house",
              PartOfSpeech.NOUN,
              "Kuća je velika.",
              "The house is big.");
      case "мир|ru|fr" ->
          phrase(
              "мир",
              VocabularyEntryType.WORD,
              "paix",
              PartOfSpeech.NOUN,
              "Мы хотим мир.",
              "Nous voulons la paix.");
      case "bonjour|fr|es" ->
          phrase(
              "bonjour",
              VocabularyEntryType.EXPRESSION,
              "hola",
              PartOfSpeech.OTHER,
              "Bonjour Marie.",
              "Hola Marie.");
      case "ねこ|ja|es" ->
          phrase(
              "ねこ", VocabularyEntryType.WORD, "gato", PartOfSpeech.NOUN, "ねこがいる。", "Hay un gato.");
      case "كتاب|ar|de" ->
          phrase(
              "كتاب",
              VocabularyEntryType.WORD,
              "Buch",
              PartOfSpeech.NOUN,
              "هذا كتاب.",
              "Das ist ein Buch.");
      case "color|en|tr" ->
          phrase(
              "color",
              VocabularyEntryType.WORD,
              "renk",
              PartOfSpeech.NOUN,
              "I like this color.",
              "Bu rengi seviyorum.");
      case "colour|en-GB|tr" ->
          phrase(
              "colour",
              VocabularyEntryType.WORD,
              "renk",
              PartOfSpeech.NOUN,
              "I like this colour.",
              "Bu rengi seviyorum.");
      default -> null;
    };
  }

  static boolean spelling(DictionaryKey key) {
    return "abondon".equals(key.normalizedWord()) && "en".equals(key.sourceLanguage());
  }

  private static DictionaryGenerationResult abandonTr() {
    return DictionaryGenerationResult.generated(
        "abandon",
        VocabularyEntryType.WORD,
        List.of(
            meaning(
                "terk etmek",
                PartOfSpeech.VERB,
                List.of("leave", "desert"),
                List.of("bırakmak"),
                List.of("retain"),
                List.of(),
                "They abandoned the building.",
                "Binayı terk ettiler."),
            meaning(
                "vazgeçmek",
                PartOfSpeech.VERB,
                List.of("give up"),
                List.of(),
                List.of(),
                List.of(),
                "He abandoned the plan.",
                "Plandan vazgeçti.")));
  }

  private static DictionaryGenerationResult bookTr() {
    return DictionaryGenerationResult.generated(
        "book",
        VocabularyEntryType.WORD,
        List.of(
            meaning(
                "kitap",
                PartOfSpeech.NOUN,
                List.of("volume"),
                List.of(),
                List.of(),
                List.of(),
                "She read a book.",
                "Bir kitap okudu."),
            meaning(
                "ayırtmak",
                PartOfSpeech.VERB,
                List.of("reserve"),
                List.of(),
                List.of(),
                List.of(),
                "We booked a table.",
                "Bir masa ayırttık.")));
  }

  private static DictionaryGenerationResult phrase(
      String word,
      VocabularyEntryType type,
      String meaning,
      PartOfSpeech pos,
      String sentence,
      String translation) {
    return DictionaryGenerationResult.generated(
        word,
        type,
        List.of(
            meaning(
                meaning, pos, List.of(), List.of(), List.of(), List.of(), sentence, translation)));
  }

  private static DictionaryMeaning meaning(
      String meaning,
      PartOfSpeech pos,
      List<String> sourceSynonyms,
      List<String> targetSynonyms,
      List<String> sourceAntonyms,
      List<String> targetAntonyms,
      String sentence,
      String translation) {
    return new DictionaryMeaning(
        meaning,
        pos,
        sourceSynonyms,
        targetSynonyms,
        sourceAntonyms,
        targetAntonyms,
        List.of(new DictionaryExample(sentence, translation)));
  }
}
