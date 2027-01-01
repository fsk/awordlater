package life.awordlater.ai.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.ai.model.ApprovedDictionaryContent;
import life.awordlater.ai.model.ContentOrigin;
import life.awordlater.ai.model.DictionaryExample;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.PartOfSpeech;
import life.awordlater.ai.model.VocabularyEntryType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SharedDictionaryRepository {

  private final JdbcTemplate jdbc;

  public SharedDictionaryRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Optional<ApprovedDictionaryContent> findApproved(DictionaryKey key, boolean mockAllowed) {
    List<Header> rows =
        jdbc.query(
            """
            select e.id as entry_id, e.status as entry_status, e.content_revision,
                   v.id as version_id, v.version_number, v.display_word, v.entry_type,
                   v.status as version_status, v.content_origin
            from shared_dictionary_entries e
            join shared_dictionary_versions v on v.id = e.current_version_id
            where e.normalized_word = ? and e.source_language = ? and e.target_language = ?
            """,
            (rs, row) ->
                new Header(
                    rs.getObject("entry_id", UUID.class),
                    rs.getString("entry_status"),
                    rs.getLong("content_revision"),
                    rs.getObject("version_id", UUID.class),
                    rs.getInt("version_number"),
                    rs.getString("display_word"),
                    rs.getString("entry_type"),
                    rs.getString("version_status"),
                    rs.getString("content_origin")),
            key.normalizedWord(),
            key.sourceLanguage(),
            key.targetLanguage());
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    Header header = rows.getFirst();
    if (!"APPROVED".equals(header.entryStatus()) || !"APPROVED".equals(header.versionStatus())) {
      return Optional.empty();
    }
    ContentOrigin origin = ContentOrigin.valueOf(header.contentOrigin());
    if (!mockAllowed && origin.mock()) {
      return Optional.empty();
    }
    return Optional.of(load(header, key, origin));
  }

  public long freshnessToken(DictionaryKey key) {
    List<Long> tokens =
        jdbc.query(
            """
            select content_revision from shared_dictionary_entries
            where normalized_word = ? and source_language = ? and target_language = ?
            """,
            (rs, row) -> rs.getLong("content_revision"),
            key.normalizedWord(),
            key.sourceLanguage(),
            key.targetLanguage());
    return tokens.isEmpty() ? 0L : tokens.getFirst();
  }

  public ApprovedDictionaryContent publish(
      DictionaryKey key,
      String displayWord,
      VocabularyEntryType entryType,
      List<DictionaryMeaning> meanings,
      String generator,
      String validator,
      ContentOrigin origin,
      Instant now) {
    UUID entryId =
        jdbc
            .query(
                """
                select id from shared_dictionary_entries
                where normalized_word = ? and source_language = ? and target_language = ?
                for update
                """,
                (rs, row) -> rs.getObject("id", UUID.class),
                key.normalizedWord(),
                key.sourceLanguage(),
                key.targetLanguage())
            .stream()
            .findFirst()
            .orElseGet(() -> insertEntry(key, now));
    Integer next =
        jdbc.queryForObject(
            """
            select coalesce(max(version_number), 0) + 1
            from shared_dictionary_versions where dictionary_entry_id = ?
            """,
            Integer.class,
            entryId);
    UUID versionId = UUID.randomUUID();
    jdbc.update(
        """
        insert into shared_dictionary_versions(
            id, dictionary_entry_id, version_number, display_word, entry_type,
            generator_provider, validator_provider, generation_policy_version,
            validation_policy_version, status, content_origin, created_at)
        values (?, ?, ?, ?, ?, ?, ?, '1', '1', 'APPROVED', ?, ?)
        """,
        versionId,
        entryId,
        next,
        displayWord,
        entryType.name(),
        generator,
        validator,
        origin.name(),
        Timestamp.from(now));
    int position = 0;
    for (DictionaryMeaning meaning : meanings) {
      UUID meaningId = UUID.randomUUID();
      jdbc.update(
          """
          insert into shared_dictionary_meanings(id, version_id, meaning, part_of_speech, position)
          values (?, ?, ?, ?, ?)
          """,
          meaningId,
          versionId,
          meaning.meaning(),
          meaning.partOfSpeech().name(),
          position++);
      saveRelations(meaningId, "SYNONYM", "SOURCE", meaning.sourceSynonyms());
      saveRelations(meaningId, "SYNONYM", "TARGET", meaning.targetSynonyms());
      saveRelations(meaningId, "ANTONYM", "SOURCE", meaning.sourceAntonyms());
      saveRelations(meaningId, "ANTONYM", "TARGET", meaning.targetAntonyms());
      DictionaryExample example = meaning.examples().getFirst();
      jdbc.update(
          """
          insert into shared_dictionary_examples(id, meaning_id, sentence, translation, position)
          values (?, ?, ?, ?, 0)
          """,
          UUID.randomUUID(),
          meaningId,
          example.sentence(),
          example.translation());
    }
    jdbc.update(
        """
        update shared_dictionary_versions
        set status = 'SUPERSEDED'
        where dictionary_entry_id = ? and id <> ? and status = 'APPROVED'
        """,
        entryId,
        versionId);
    jdbc.update(
        """
        update shared_dictionary_entries
        set current_version_id = ?, status = 'APPROVED',
            content_revision = content_revision + 1, updated_at = ?
        where id = ?
        """,
        versionId,
        Timestamp.from(now),
        entryId);
    return findApproved(key, true).orElseThrow();
  }

  public void invalidate(UUID entryId, Instant now) {
    jdbc.update(
        """
        update shared_dictionary_entries
        set status = 'INVALIDATED', content_revision = content_revision + 1, updated_at = ?
        where id = ?
        """,
        Timestamp.from(now),
        entryId);
    jdbc.update(
        """
        update shared_dictionary_versions
        set status = 'INVALIDATED'
        where dictionary_entry_id = ? and status = 'APPROVED'
        """,
        entryId);
  }

  public Optional<DictionaryKey> keyOf(UUID entryId) {
    return jdbc
        .query(
            """
            select normalized_word, source_language, target_language
            from shared_dictionary_entries where id = ?
            """,
            (rs, row) ->
                new DictionaryKey(
                    rs.getString("normalized_word"),
                    rs.getString("source_language"),
                    rs.getString("target_language")),
            entryId)
        .stream()
        .findFirst();
  }

  public boolean versionBelongsToEntry(UUID entryId, UUID versionId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from shared_dictionary_versions
            where id = ? and dictionary_entry_id = ?
            """,
            Integer.class,
            versionId,
            entryId);
    return count != null && count == 1;
  }

  public Optional<UUID> versionId(UUID entryId, int versionNumber) {
    return jdbc
        .query(
            """
            select id from shared_dictionary_versions
            where dictionary_entry_id = ? and version_number = ?
            """,
            (rs, row) -> rs.getObject("id", UUID.class),
            entryId,
            versionNumber)
        .stream()
        .findFirst();
  }

  private UUID insertEntry(DictionaryKey key, Instant now) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        insert into shared_dictionary_entries(
            id, normalized_word, source_language, target_language, status,
            content_revision, created_at, updated_at)
        values (?, ?, ?, ?, 'UNDER_REVIEW', 0, ?, ?)
        on conflict (normalized_word, source_language, target_language) do nothing
        """,
        id,
        key.normalizedWord(),
        key.sourceLanguage(),
        key.targetLanguage(),
        Timestamp.from(now),
        Timestamp.from(now));
    return jdbc.queryForObject(
        """
        select id from shared_dictionary_entries
        where normalized_word = ? and source_language = ? and target_language = ?
        """,
        UUID.class,
        key.normalizedWord(),
        key.sourceLanguage(),
        key.targetLanguage());
  }

  private ApprovedDictionaryContent load(Header header, DictionaryKey key, ContentOrigin origin) {
    List<MeaningRow> meaningRows =
        jdbc.query(
            """
            select id, meaning, part_of_speech
            from shared_dictionary_meanings
            where version_id = ?
            order by position
            """,
            (rs, row) ->
                new MeaningRow(
                    rs.getObject("id", UUID.class),
                    rs.getString("meaning"),
                    rs.getString("part_of_speech")),
            header.versionId());
    List<RelationRow> relationRows =
        jdbc.query(
            """
            select r.meaning_id, r.relation_type, r.language_side, r.text
            from shared_dictionary_relations r
            join shared_dictionary_meanings m on m.id = r.meaning_id
            where m.version_id = ?
            order by m.position, r.relation_type, r.language_side, r.position
            """,
            (rs, row) ->
                new RelationRow(
                    rs.getObject("meaning_id", UUID.class),
                    rs.getString("relation_type"),
                    rs.getString("language_side"),
                    rs.getString("text")),
            header.versionId());
    List<ExampleRow> exampleRows =
        jdbc.query(
            """
            select e.meaning_id, e.sentence, e.translation
            from shared_dictionary_examples e
            join shared_dictionary_meanings m on m.id = e.meaning_id
            where m.version_id = ?
            order by m.position, e.position
            """,
            (rs, row) ->
                new ExampleRow(
                    rs.getObject("meaning_id", UUID.class),
                    rs.getString("sentence"),
                    rs.getString("translation")),
            header.versionId());
    List<DictionaryMeaning> meanings = new ArrayList<>();
    for (MeaningRow meaning : meaningRows) {
      meanings.add(
          new DictionaryMeaning(
              meaning.meaning(),
              PartOfSpeech.valueOf(meaning.partOfSpeech()),
              texts(relationRows, meaning.id(), "SYNONYM", "SOURCE"),
              texts(relationRows, meaning.id(), "SYNONYM", "TARGET"),
              texts(relationRows, meaning.id(), "ANTONYM", "SOURCE"),
              texts(relationRows, meaning.id(), "ANTONYM", "TARGET"),
              examples(exampleRows, meaning.id())));
    }
    return new ApprovedDictionaryContent(
        header.entryId(),
        header.versionId(),
        header.versionNumber(),
        header.displayWord(),
        key.sourceLanguage(),
        key.targetLanguage(),
        VocabularyEntryType.valueOf(header.entryType()),
        meanings,
        header.contentRevision(),
        origin);
  }

  private static List<String> texts(
      List<RelationRow> rows, UUID meaningId, String type, String side) {
    List<String> values = new ArrayList<>();
    for (RelationRow row : rows) {
      if (row.meaningId().equals(meaningId)
          && row.relationType().equals(type)
          && row.languageSide().equals(side)) {
        values.add(row.text());
      }
    }
    return values;
  }

  private static List<DictionaryExample> examples(List<ExampleRow> rows, UUID meaningId) {
    List<DictionaryExample> values = new ArrayList<>();
    for (ExampleRow row : rows) {
      if (row.meaningId().equals(meaningId)) {
        values.add(new DictionaryExample(row.sentence(), row.translation()));
      }
    }
    return values;
  }

  private void saveRelations(UUID meaningId, String type, String side, List<String> values) {
    int position = 0;
    for (String value : values) {
      jdbc.update(
          """
          insert into shared_dictionary_relations(
              id, meaning_id, language_side, relation_type, text, position)
          values (?, ?, ?, ?, ?, ?)
          """,
          UUID.randomUUID(),
          meaningId,
          side,
          type,
          value,
          position++);
    }
  }

  private record Header(
      UUID entryId,
      String entryStatus,
      long contentRevision,
      UUID versionId,
      int versionNumber,
      String displayWord,
      String entryType,
      String versionStatus,
      String contentOrigin) {}

  private record MeaningRow(UUID id, String meaning, String partOfSpeech) {}

  private record RelationRow(
      UUID meaningId, String relationType, String languageSide, String text) {}

  private record ExampleRow(UUID meaningId, String sentence, String translation) {}
}
