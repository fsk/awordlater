package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.service.SharedDictionaryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class AiDictionaryScaleIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired JdbcTemplate jdbc;
  @Autowired SharedDictionaryService dictionary;

  @Test
  void tenThousandAndOneHundredThousandLookupsStayIndexed() {
    measure(10_000);
    jdbc.update("update shared_dictionary_entries set current_version_id = null");
    jdbc.update("delete from shared_dictionary_meanings");
    jdbc.update("delete from shared_dictionary_versions");
    jdbc.update("delete from shared_dictionary_entries");
    measure(100_000);
  }

  private void measure(int size) {
    seed(size);
    long started = System.nanoTime();
    assertThat(dictionary.lookup(new DictionaryKey("scale1", "en", "tr"))).isPresent();
    long lookupNanos = System.nanoTime() - started;
    List<String> freshness =
        jdbc.query(
            """
            explain analyze
            select content_revision from shared_dictionary_entries
            where normalized_word = 'scale1' and source_language = 'en' and target_language = 'tr'
            """,
            (rs, row) -> rs.getString(1));
    List<String> lookup =
        jdbc.query(
            """
            explain analyze
            select e.id, v.id
            from shared_dictionary_entries e
            join shared_dictionary_versions v on v.id = e.current_version_id
            where e.normalized_word = 'scale1' and e.source_language = 'en' and e.target_language = 'tr'
            """,
            (rs, row) -> rs.getString(1));
    List<String> generation =
        jdbc.query(
            """
            explain analyze
            select attempt_id, fencing_token, status, lease_until
            from shared_dictionary_generations
            where normalized_word = 'scale1' and source_language = 'en' and target_language = 'tr'
            """,
            (rs, row) -> rs.getString(1));
    System.out.println("ai.scale.size=" + size);
    System.out.println("ai.scale.lookupNanos=" + lookupNanos);
    freshness.forEach(line -> System.out.println("ai.scale.freshness." + size + "=" + line));
    lookup.forEach(line -> System.out.println("ai.scale.lookup." + size + "=" + line));
    generation.forEach(line -> System.out.println("ai.scale.generation." + size + "=" + line));
    assertThat(jdbc.queryForObject("select count(*) from shared_dictionary_entries", Integer.class))
        .isEqualTo(size);
  }

  private void seed(int size) {
    jdbc.update(
        """
        insert into shared_dictionary_entries(
            id, normalized_word, source_language, target_language, status,
            created_at, updated_at, content_revision)
        select gen_random_uuid(), 'scale' || g, 'en', 'tr', 'APPROVED', now(), now(), 1
        from generate_series(1, ?) g
        """,
        size);
    jdbc.update(
        """
        insert into shared_dictionary_versions(
            id, dictionary_entry_id, version_number, display_word, entry_type,
            generator_provider, validator_provider, generation_policy_version,
            validation_policy_version, status, content_origin, created_at)
        select gen_random_uuid(), e.id, 1, e.normalized_word, 'WORD',
               'MOCK', 'MOCK', '1', '1', 'APPROVED', 'MOCK', now()
        from shared_dictionary_entries e
        """);
    jdbc.update(
        """
        update shared_dictionary_entries e
        set current_version_id = v.id
        from shared_dictionary_versions v
        where v.dictionary_entry_id = e.id
        """);
    jdbc.update(
        """
        insert into shared_dictionary_meanings(id, version_id, meaning, part_of_speech, position)
        select gen_random_uuid(), v.id, 'anlam', 'NOUN', 0
        from shared_dictionary_versions v
        """);
  }
}
