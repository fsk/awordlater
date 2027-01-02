package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.usage.MembershipFixtures;
import life.awordlater.word.VocabularyFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpMethod;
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
class LearningInvariantIT {

  private static final long SEED = 20270102L;

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    http = new AiHttpSupport(rest, mapper, jdbc, port);
  }

  @Test
  void everyAccessibleActiveWordKeepsAClassifiableLifecycle() throws Exception {
    Random random = new Random(SEED);
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    try {
      for (int i = 0; i < 8; i++) {
        http.post(
            "/v1/words",
            VocabularyFixtures.payload("inv" + i, "anlam"),
            owner.token(),
            HttpStatus.CREATED);
      }
      for (int step = 0; step < 40; step++) {
        int action = random.nextInt(8);
        UUID wordId = anyActiveWord(owner.id());
        if (wordId == null && action >= 2) {
          continue;
        }
        switch (action) {
          case 0 -> deliver(owner, "RANDOM");
          case 1 -> deliver(owner, "SPACED_REPETITION");
          case 2 ->
              http.put(
                  "/v1/words/" + wordId + "/learned",
                  Map.of("learned", true),
                  owner.token(),
                  HttpStatus.OK);
          case 3 ->
              http.put(
                  "/v1/words/" + wordId + "/learned",
                  Map.of("learned", false),
                  owner.token(),
                  HttpStatus.OK);
          case 4 ->
              http.exchange(
                  "/v1/words/" + wordId,
                  HttpMethod.DELETE,
                  null,
                  owner.token(),
                  HttpStatus.NO_CONTENT);
          case 5 -> restoreIfRecycled(owner, wordId);
          case 6 ->
              http.put(
                  "/v1/words/" + wordId,
                  VocabularyFixtures.update(wordName(wordId), "anlam" + step),
                  owner.token(),
                  HttpStatus.OK);
          default -> assessOutstanding(owner);
        }
        assertInvariant(owner.id());
      }
    } catch (AssertionError | Exception failure) {
      throw new AssertionError("lifecycle invariant failed seed=" + SEED, failure);
    }
  }

  private void assertInvariant(UUID ownerId) {
    Integer unclassified =
        jdbc.queryForObject(
            """
            select count(*)
            from words w
            left join learning_progress p on p.word_id = w.id
            left join learning_retention r on r.word_id = w.id
            where w.owner_id = ?
              and w.deleted_at is null
              and not (
                (w.learned_at is null and p.word_id is null)
                or (w.learned_at is null and p.reactivation_pending = true)
                or (w.learned_at is null and p.next_review_at is not null and p.scheduled_kind is not null)
                or (w.learned_at is not null and (r.word_id is null or r.active = false or r.next_retention_at is not null))
              )
            """,
            Integer.class,
            ownerId);
    assertThat(unclassified).isZero();
    Integer invisible =
        jdbc.queryForObject(
            """
            select count(*)
            from words w
            join learning_progress p on p.word_id = w.id
            where w.owner_id = ?
              and w.deleted_at is null
              and w.learned_at is null
              and p.reactivation_pending = false
              and (p.next_review_at is null or p.scheduled_kind is null)
            """,
            Integer.class,
            ownerId);
    assertThat(invisible).isZero();
  }

  private void deliver(AiHttpSupport.Account owner, String mode) throws Exception {
    http.post(
        "/v1/learning/flashcards/next",
        Map.of("requestId", UUID.randomUUID(), "mode", mode),
        owner.token(),
        HttpStatus.OK);
  }

  private void assessOutstanding(AiHttpSupport.Account owner) throws Exception {
    UUID interaction =
        jdbc
            .query(
                """
                select id from learning_interactions
                where owner_id = ? and assessed_at is null
                order by delivered_at desc
                limit 1
                """,
                (rs, row) -> rs.getObject("id", UUID.class),
                owner.id())
            .stream()
            .findFirst()
            .orElse(null);
    if (interaction == null) {
      return;
    }
    org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
    headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
    headers.setBearerAuth(owner.token());
    var response =
        rest.exchange(
            "http://127.0.0.1:" + port + "/v1/learning/flashcards/" + interaction + "/assessment",
            org.springframework.http.HttpMethod.POST,
            new org.springframework.http.HttpEntity<>(Map.of("result", "REMEMBERED"), headers),
            String.class);
    int status = response.getStatusCode().value();
    if (status != 200 && status != 404 && status != 409) {
      throw new AssertionError("unexpected assessment status " + status);
    }
  }

  private void restoreIfRecycled(AiHttpSupport.Account owner, UUID wordId) throws Exception {
    Boolean recycled =
        jdbc.queryForObject(
            "select deleted_at is not null from words where id = ?", Boolean.class, wordId);
    if (Boolean.TRUE.equals(recycled)) {
      http.post("/v1/words/" + wordId + "/restore", Map.of(), owner.token(), HttpStatus.OK);
    }
  }

  private UUID anyActiveWord(UUID ownerId) {
    return jdbc
        .query(
            "select id from words where owner_id = ? and deleted_at is null order by word limit 1",
            (rs, row) -> rs.getObject("id", UUID.class),
            ownerId)
        .stream()
        .findFirst()
        .orElse(null);
  }

  private String wordName(UUID wordId) {
    return jdbc.queryForObject("select word from words where id = ?", String.class, wordId);
  }
}
