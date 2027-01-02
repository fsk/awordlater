package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.learning.dto.request.NextFlashcardRequest;
import life.awordlater.learning.service.FlashcardService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.MembershipFixtures;
import life.awordlater.word.VocabularyFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@ActiveProfiles("test")
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class LearningAlgorithmIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired FlashcardService flashcards;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    http = new AiHttpSupport(rest, mapper, jdbc, port);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 2, 10, 100, 500})
  void randomCycleSelectsEachEligibleWordOnce(int size) throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    insertWords(owner.id(), size);
    if (size == 0) {
      JsonNode empty =
          http.post(
              "/v1/learning/flashcards/next",
              Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
              owner.token(),
              HttpStatus.OK);
      assertThat(empty.get("status").asText()).isEqualTo("EMPTY");
      return;
    }
    Set<UUID> selected = new HashSet<>();
    AccountPrincipal principal = new AccountPrincipal(owner.id(), java.time.ZoneOffset.UTC);
    String last = null;
    for (int i = 0; i < size; i++) {
      var card = flashcards.next(principal, new NextFlashcardRequest(UUID.randomUUID(), "RANDOM"));
      assertThat(card.status()).isEqualTo("DELIVERED");
      assertThat(selected.add(card.wordId())).isTrue();
      last = card.word();
    }
    assertThat(selected).hasSize(size);
    if (size >= 2) {
      var next = flashcards.next(principal, new NextFlashcardRequest(UUID.randomUUID(), "RANDOM"));
      assertThat(next.word()).isNotEqualTo(last);
    }
  }

  @Test
  void thousandAndTenThousandWordCyclesStayUnique() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    insertWords(owner.id(), 1_000);
    AccountPrincipal principal = new AccountPrincipal(owner.id(), java.time.ZoneOffset.UTC);
    Set<UUID> selected = new HashSet<>();
    for (int i = 0; i < 1_000; i++) {
      var card = flashcards.next(principal, new NextFlashcardRequest(UUID.randomUUID(), "RANDOM"));
      assertThat(selected.add(card.wordId())).isTrue();
    }
    assertThat(selected).hasSize(1_000);

    AiHttpSupport.Account large = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, large.id());
    insertWords(large.id(), 10_000);
    AccountPrincipal largePrincipal = new AccountPrincipal(large.id(), java.time.ZoneOffset.UTC);
    Set<UUID> largeSelected = new HashSet<>();
    for (int i = 0; i < 10_000; i++) {
      var card =
          flashcards.next(largePrincipal, new NextFlashcardRequest(UUID.randomUUID(), "RANDOM"));
      assertThat(largeSelected.add(card.wordId())).isTrue();
    }
    assertThat(largeSelected).hasSize(10_000);
  }

  @Test
  void newlyAddedWordJoinsTheCurrentCycle() throws Exception {
    AiHttpSupport.Account owner = http.register();
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    http.post(
        "/v1/words", VocabularyFixtures.payload("beta", "b"), owner.token(), HttpStatus.CREATED);
    JsonNode first =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
            owner.token(),
            HttpStatus.OK);
    http.post(
        "/v1/words", VocabularyFixtures.payload("gamma", "c"), owner.token(), HttpStatus.CREATED);
    Set<String> rest = new HashSet<>();
    rest.add(
        http.post(
                "/v1/learning/flashcards/next",
                Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
                owner.token(),
                HttpStatus.OK)
            .get("word")
            .asText());
    rest.add(
        http.post(
                "/v1/learning/flashcards/next",
                Map.of("requestId", UUID.randomUUID(), "mode", "RANDOM"),
                owner.token(),
                HttpStatus.OK)
            .get("word")
            .asText());
    Set<String> cycle = new HashSet<>(rest);
    cycle.add(first.get("word").asText());
    assertThat(cycle).containsExactlyInAnyOrder("alpha", "beta", "gamma");
  }

  private void insertWords(UUID ownerId, int size) {
    for (int i = 0; i < size; i++) {
      UUID wordId = UUID.randomUUID();
      String word = "w" + i;
      jdbc.update(
          """
          insert into words(
              id, owner_id, word, normalized_word, source_language, target_language,
              created_at, updated_at, version, content_revision, eligibility_changed_at,
              eligibility_revision)
          values (?, ?, ?, ?, 'en', 'tr', now(), now(), 0, 0, now(), 1)
          """,
          wordId,
          ownerId,
          word,
          word);
      jdbc.update(
          "insert into word_senses(id, word_id, meaning, position) values (?, ?, ?, 0)",
          UUID.randomUUID(),
          wordId,
          "m" + i);
    }
    jdbc.update(
        """
        insert into word_eligibility_state(owner_id, revision)
        values (?, 1)
        on conflict (owner_id) do update
          set revision = word_eligibility_state.revision + 1
        """,
        ownerId);
  }
}
