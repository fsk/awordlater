package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.learning.dto.request.NextFlashcardRequest;
import life.awordlater.learning.service.FlashcardService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.MembershipFixtures;
import life.awordlater.usage.SqlStatementCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@ActiveProfiles("test")
@Import(LearningPerformanceIT.SqlCaptureConfiguration.class)
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class LearningPerformanceIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;
  @Autowired FlashcardService flashcards;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    http = new AiHttpSupport(rest, mapper, jdbc, port);
    sql().clear();
  }

  @Test
  void nextCardQueryCountDoesNotGrowWithVocabularySize() throws Exception {
    int small = measure(100);
    int medium = measure(1_000);
    int large = measure(10_000);
    int heavy = measure(100_000);
    assertThat(medium).isLessThanOrEqualTo(small + 4);
    assertThat(large).isLessThanOrEqualTo(small + 4);
    assertThat(heavy).isLessThanOrEqualTo(small + 4);
    System.out.println("learning.next.prepared.100=" + small);
    System.out.println("learning.next.prepared.1000=" + medium);
    System.out.println("learning.next.prepared.10000=" + large);
    System.out.println("learning.next.prepared.100000=" + heavy);
    percentiles(100, "RANDOM");
    percentiles(1_000, "RANDOM");
    percentiles(10_000, "RANDOM");
    percentiles(100_000, "RANDOM");
    percentiles(100, "SPACED_REPETITION");
    percentiles(1_000, "SPACED_REPETITION");
    percentiles(10_000, "SPACED_REPETITION");
    percentiles(100_000, "SPACED_REPETITION");
  }

  private void percentiles(int size, String mode) throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    insertWords(owner.id(), size);
    AccountPrincipal principal = new AccountPrincipal(owner.id(), ZoneOffset.UTC);
    for (int i = 0; i < 10; i++) {
      flashcards.next(principal, new NextFlashcardRequest(UUID.randomUUID(), mode));
    }
    long[] samples = new long[100];
    int failed = 0;
    for (int i = 0; i < samples.length; i++) {
      long started = System.nanoTime();
      try {
        flashcards.next(principal, new NextFlashcardRequest(UUID.randomUUID(), mode));
        samples[i] = System.nanoTime() - started;
      } catch (RuntimeException exception) {
        failed++;
        samples[i] = Long.MAX_VALUE;
      }
    }
    java.util.Arrays.sort(samples);
    String prefix = "learning.next." + mode + ".";
    System.out.println(prefix + "p50Ms." + size + "=" + samples[49] / 1_000_000.0);
    System.out.println(prefix + "p95Ms." + size + "=" + samples[94] / 1_000_000.0);
    System.out.println(prefix + "p99Ms." + size + "=" + samples[98] / 1_000_000.0);
    System.out.println(prefix + "maxMs." + size + "=" + samples[99] / 1_000_000.0);
    System.out.println(prefix + "avgMs." + size + "=" + averageMs(samples, failed));
    System.out.println(prefix + "warmup." + size + "=10");
    System.out.println(prefix + "samples." + size + "=100");
    System.out.println(prefix + "failed." + size + "=" + failed);
  }

  private static double averageMs(long[] samples, int failed) {
    long sum = 0;
    int counted = 0;
    for (long sample : samples) {
      if (sample != Long.MAX_VALUE) {
        sum += sample;
        counted++;
      }
    }
    return counted == 0 ? -1 : (sum / (double) counted) / 1_000_000.0;
  }

  private int measure(int size) throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    insertWords(owner.id(), size);
    AccountPrincipal principal = new AccountPrincipal(owner.id(), ZoneOffset.UTC);
    flashcards.next(principal, new NextFlashcardRequest(UUID.randomUUID(), "RANDOM"));
    sql().clear();
    long started = System.nanoTime();
    flashcards.next(principal, new NextFlashcardRequest(UUID.randomUUID(), "RANDOM"));
    long elapsed = System.nanoTime() - started;
    int prepared = sql().preparedStatements();
    System.out.println("learning.next.nanos." + size + "=" + elapsed);
    List<String> explain =
        jdbc.query(
            """
            explain (analyze, buffers)
            select c.word_id
            from learning_study_round_words c
            where c.round_id = (
              select round_id from learning_study_rounds
              where owner_id = ? and mode = 'RANDOM')
              and c.selected_at is null
              and exists (
                select 1 from words w
                where w.id = c.word_id
                  and w.owner_id = ?
                  and w.deleted_at is null
                  and w.learned_at is null)
            order by c.selection_key, c.word_id
            limit 1
            """,
            (rs, row) -> rs.getString(1),
            owner.id(),
            owner.id());
    explain.forEach(line -> System.out.println("explain." + size + "=" + line));
    return prepared;
  }

  private void insertWords(UUID ownerId, int size) {
    List<Object[]> words = new ArrayList<>();
    List<Object[]> senses = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      UUID wordId = UUID.randomUUID();
      String word = "p" + size + "x" + i;
      words.add(new Object[] {wordId, ownerId, word, word});
      senses.add(new Object[] {UUID.randomUUID(), wordId, "m"});
    }
    jdbc.batchUpdate(
        """
        insert into words(
            id, owner_id, word, normalized_word, source_language, target_language,
            created_at, updated_at, version, content_revision, eligibility_changed_at,
            eligibility_revision)
        values (?, ?, ?, ?, 'en', 'tr', now(), now(), 0, 0, now(), 1)
        """,
        words);
    jdbc.batchUpdate(
        "insert into word_senses(id, word_id, meaning, position) values (?, ?, ?, 0)", senses);
    jdbc.update(
        """
        insert into word_eligibility_state(owner_id, revision)
        values (?, 1)
        on conflict (owner_id) do update
          set revision = word_eligibility_state.revision + 1
        """,
        ownerId);
    jdbc.execute("analyze words");
    jdbc.execute("analyze learning_study_round_words");
    jdbc.execute("analyze learning_study_rounds");
  }

  private SqlStatementCapture sql() {
    return (SqlStatementCapture) dataSource;
  }

  @TestConfiguration
  static class SqlCaptureConfiguration {
    @Bean
    static BeanPostProcessor sqlCaptureProcessor() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (bean instanceof DataSource captured && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(captured);
          }
          return bean;
        }
      };
    }
  }
}
