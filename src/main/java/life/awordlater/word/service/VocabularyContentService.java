package life.awordlater.word.service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.word.dto.request.ExampleRequest;
import life.awordlater.word.dto.request.SenseRequest;
import life.awordlater.word.dto.request.SenseUpdateRequest;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.entity.WordExampleEntity;
import life.awordlater.word.entity.WordLexicalRelationEntity;
import life.awordlater.word.entity.WordSenseEntity;
import life.awordlater.word.model.LanguageSide;
import life.awordlater.word.model.LexicalRelationType;
import life.awordlater.word.repository.WordExampleRepository;
import life.awordlater.word.repository.WordLexicalRelationRepository;
import life.awordlater.word.repository.WordSenseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class VocabularyContentService {

  static final int TEMP_POSITION_BASE = 10_000;

  private final WordSenseRepository senses;
  private final WordLexicalRelationRepository relations;
  private final WordExampleRepository examples;

  void createSenses(UUID wordId, List<SenseRequest> requests) {
    int position = 0;
    for (SenseRequest request : requests) {
      WordSenseEntity sense =
          senses.save(WordSenseEntity.create(wordId, request.meaning().trim(), position++));
      sense.replacePartOfSpeech(normalizedPartOfSpeech(request.partOfSpeech()));
      senses.save(sense);
      replaceChildren(
          sense.getId(),
          request.sourceSynonyms(),
          request.targetSynonyms(),
          request.sourceAntonyms(),
          request.targetAntonyms(),
          request.examples());
    }
  }

  String educationalFingerprint(WordEntity word) {
    StringBuilder fingerprint = new StringBuilder();
    fingerprint
        .append(word.getWord())
        .append('\n')
        .append(word.getSourceLanguage())
        .append('\n')
        .append(word.getTargetLanguage())
        .append('\n')
        .append(word.getEntryType())
        .append('\n');
    List<WordSenseEntity> ordered = senses.findByWordIdOrderByPositionAsc(word.getId());
    List<UUID> senseIds = ordered.stream().map(WordSenseEntity::getId).toList();
    Map<UUID, List<WordLexicalRelationEntity>> relationsBySense = new HashMap<>();
    Map<UUID, List<WordExampleEntity>> examplesBySense = new HashMap<>();
    if (!senseIds.isEmpty()) {
      for (WordLexicalRelationEntity relation :
          relations.findBySenseIdInOrderByPositionAsc(senseIds)) {
        relationsBySense
            .computeIfAbsent(relation.getSenseId(), ignored -> new java.util.ArrayList<>())
            .add(relation);
      }
      for (WordExampleEntity example : examples.findBySenseIdInOrderByPositionAsc(senseIds)) {
        examplesBySense
            .computeIfAbsent(example.getSenseId(), ignored -> new java.util.ArrayList<>())
            .add(example);
      }
    }
    for (WordSenseEntity sense : ordered) {
      fingerprint
          .append(sense.getMeaning())
          .append('\n')
          .append(sense.getPartOfSpeech())
          .append('\n');
      for (WordLexicalRelationEntity relation :
          relationsBySense.getOrDefault(sense.getId(), List.of())) {
        fingerprint
            .append(relation.getRelationType())
            .append(':')
            .append(relation.getLanguageSide())
            .append(':')
            .append(relation.getText())
            .append('\n');
      }
      for (WordExampleEntity example : examplesBySense.getOrDefault(sense.getId(), List.of())) {
        fingerprint
            .append(example.getSentence())
            .append(':')
            .append(example.getTranslation())
            .append('\n');
      }
    }
    return fingerprint.toString();
  }

  void updateSenses(UUID wordId, List<SenseUpdateRequest> requests) {
    List<WordSenseEntity> existing = senses.findByWordIdOrderByPositionAsc(wordId);
    Map<UUID, WordSenseEntity> byId = new HashMap<>();
    for (WordSenseEntity sense : existing) {
      byId.put(sense.getId(), sense);
    }
    Set<UUID> seen = new HashSet<>();
    for (SenseUpdateRequest request : requests) {
      if (request.id() == null) {
        continue;
      }
      if (!seen.add(request.id())) {
        throw new BusinessException(ErrorCode.VALIDATION_ERROR);
      }
      WordSenseEntity sense = byId.get(request.id());
      if (sense == null || !sense.getWordId().equals(wordId)) {
        throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
      }
    }
    for (WordSenseEntity sense : existing) {
      if (!seen.contains(sense.getId())) {
        deleteSense(sense);
      }
    }
    senses.flush();
    relations.flush();
    examples.flush();
    int temp = TEMP_POSITION_BASE;
    for (WordSenseEntity sense : senses.findByWordIdOrderByPositionAsc(wordId)) {
      sense.changePosition(temp++);
      senses.save(sense);
    }
    senses.flush();
    int position = 0;
    for (SenseUpdateRequest request : requests) {
      WordSenseEntity sense;
      if (request.id() == null) {
        sense = senses.save(WordSenseEntity.create(wordId, request.meaning().trim(), position));
      } else {
        sense = byId.get(request.id());
        sense.replaceMeaning(request.meaning().trim());
        sense.changePosition(position);
      }
      sense.replacePartOfSpeech(normalizedPartOfSpeech(request.partOfSpeech()));
      senses.save(sense);
      replaceChildren(
          sense.getId(),
          request.sourceSynonyms(),
          request.targetSynonyms(),
          request.sourceAntonyms(),
          request.targetAntonyms(),
          request.examples());
      position++;
    }
  }

  void deleteChildren(UUID wordId) {
    List<UUID> senseIds =
        senses.findByWordIdOrderByPositionAsc(wordId).stream().map(WordSenseEntity::getId).toList();
    if (!senseIds.isEmpty()) {
      relations.deleteBySenseIdIn(senseIds);
      examples.deleteBySenseIdIn(senseIds);
    }
    senses.deleteByWordId(wordId);
    relations.flush();
    examples.flush();
    senses.flush();
  }

  String normalizedEntryType(String entryType) {
    if (entryType == null || entryType.isBlank()) {
      return null;
    }
    return switch (entryType.trim()) {
      case "WORD", "PHRASAL_VERB", "IDIOM", "EXPRESSION" -> entryType.trim();
      default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    };
  }

  private String normalizedPartOfSpeech(String partOfSpeech) {
    if (partOfSpeech == null || partOfSpeech.isBlank()) {
      return null;
    }
    return switch (partOfSpeech.trim()) {
      case "NOUN",
          "VERB",
          "ADJECTIVE",
          "ADVERB",
          "PRONOUN",
          "PREPOSITION",
          "CONJUNCTION",
          "INTERJECTION",
          "DETERMINER",
          "OTHER" ->
          partOfSpeech.trim();
      default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    };
  }

  private void deleteSense(WordSenseEntity sense) {
    relations.deleteBySenseIdIn(List.of(sense.getId()));
    examples.deleteBySenseIdIn(List.of(sense.getId()));
    senses.delete(sense);
  }

  private void replaceChildren(
      UUID senseId,
      List<String> sourceSynonyms,
      List<String> targetSynonyms,
      List<String> sourceAntonyms,
      List<String> targetAntonyms,
      List<ExampleRequest> exampleRequests) {
    relations.deleteBySenseIdIn(List.of(senseId));
    examples.deleteBySenseIdIn(List.of(senseId));
    relations.flush();
    examples.flush();
    saveRelations(senseId, LexicalRelationType.SYNONYM, LanguageSide.SOURCE, sourceSynonyms);
    saveRelations(senseId, LexicalRelationType.SYNONYM, LanguageSide.TARGET, targetSynonyms);
    saveRelations(senseId, LexicalRelationType.ANTONYM, LanguageSide.SOURCE, sourceAntonyms);
    saveRelations(senseId, LexicalRelationType.ANTONYM, LanguageSide.TARGET, targetAntonyms);
    saveExamples(senseId, exampleRequests);
  }

  private void saveRelations(
      UUID senseId, LexicalRelationType type, LanguageSide side, List<String> values) {
    if (values == null) {
      return;
    }
    int position = 0;
    for (String value : values) {
      relations.save(
          WordLexicalRelationEntity.create(senseId, type, side, value.trim(), position++));
    }
  }

  private void saveExamples(UUID senseId, List<ExampleRequest> values) {
    if (values == null) {
      return;
    }
    int position = 0;
    for (ExampleRequest value : values) {
      examples.save(
          WordExampleEntity.create(
              senseId,
              value.sentence().trim(),
              value.translation() == null || value.translation().isBlank()
                  ? null
                  : value.translation().trim(),
              position++));
    }
  }
}
