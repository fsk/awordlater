package life.awordlater.ai.policy;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import life.awordlater.ai.model.DictionaryExample;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.PartOfSpeech;
import life.awordlater.ai.model.VocabularyEntryType;
import life.awordlater.ai.provider.DictionaryGenerationResult;
import life.awordlater.ai.provider.GenerationOutcome;
import life.awordlater.word.model.WordNormalizationPolicy;
import org.springframework.stereotype.Component;

@Component
public class AiContentValidationPolicy {

  public boolean structurallyValid(
      String expectedWord,
      String sourceLanguage,
      String targetLanguage,
      DictionaryGenerationResult result) {
    if (result == null || result.outcome() != GenerationOutcome.GENERATED) {
      return false;
    }
    if (result.displayWord() == null || result.displayWord().isBlank()) {
      return false;
    }
    if (!WordNormalizationPolicy.normalize(result.displayWord(), sourceLanguage)
        .equals(WordNormalizationPolicy.normalize(expectedWord, sourceLanguage))) {
      return false;
    }
    if (result.entryType() == null || !supported(result.entryType())) {
      return false;
    }
    List<DictionaryMeaning> meanings = result.meanings();
    if (meanings.size() < 1 || meanings.size() > 5) {
      return false;
    }
    Set<String> seenMeanings = new HashSet<>();
    for (DictionaryMeaning meaning : meanings) {
      if (!validMeaning(meaning, sourceLanguage, targetLanguage, seenMeanings)) {
        return false;
      }
    }
    return true;
  }

  private boolean validMeaning(
      DictionaryMeaning meaning,
      String sourceLanguage,
      String targetLanguage,
      Set<String> seenMeanings) {
    if (meaning == null
        || meaning.meaning() == null
        || meaning.meaning().isBlank()
        || meaning.meaning().length() > 300
        || meaning.partOfSpeech() == null
        || !supported(meaning.partOfSpeech())) {
      return false;
    }
    String normalizedMeaning = meaning.meaning().trim().toLowerCase(Locale.ROOT);
    if (!seenMeanings.add(normalizedMeaning)) {
      return false;
    }
    if (!validRelations(meaning.sourceSynonyms(), sourceLanguage)
        || !validRelations(meaning.targetSynonyms(), targetLanguage)
        || !validRelations(meaning.sourceAntonyms(), sourceLanguage)
        || !validRelations(meaning.targetAntonyms(), targetLanguage)) {
      return false;
    }
    if (overlaps(meaning.sourceSynonyms(), meaning.sourceAntonyms(), sourceLanguage)
        || overlaps(meaning.targetSynonyms(), meaning.targetAntonyms(), targetLanguage)) {
      return false;
    }
    if (meaning.examples().size() != 1) {
      return false;
    }
    DictionaryExample example = meaning.examples().getFirst();
    return example.sentence() != null
        && !example.sentence().isBlank()
        && example.sentence().length() <= 500
        && example.translation() != null
        && !example.translation().isBlank()
        && example.translation().length() <= 500;
  }

  private boolean validRelations(List<String> values, String language) {
    if (values.size() > 3) {
      return false;
    }
    Set<String> seen = new HashSet<>();
    for (String value : values) {
      if (value == null || value.isBlank() || value.length() > 150) {
        return false;
      }
      if (!seen.add(WordNormalizationPolicy.normalize(value, language))) {
        return false;
      }
    }
    return true;
  }

  private boolean overlaps(List<String> left, List<String> right, String language) {
    Set<String> normalized = new HashSet<>();
    for (String value : left) {
      normalized.add(WordNormalizationPolicy.normalize(value, language));
    }
    for (String value : right) {
      if (normalized.contains(WordNormalizationPolicy.normalize(value, language))) {
        return true;
      }
    }
    return false;
  }

  private static boolean supported(VocabularyEntryType type) {
    return type != null;
  }

  private static boolean supported(PartOfSpeech partOfSpeech) {
    return partOfSpeech != null;
  }
}
