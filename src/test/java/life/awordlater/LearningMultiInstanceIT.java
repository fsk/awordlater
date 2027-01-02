package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.ZoneOffset;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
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
class LearningMultiInstanceIT {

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
  void twoInstancesShareOneSpacedRoundAndDoNotRedeliverTheSameOutstandingWord() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    http.post(
        "/v1/words", VocabularyFixtures.payload("alpha", "a"), owner.token(), HttpStatus.CREATED);
    http.post(
        "/v1/words", VocabularyFixtures.payload("beta", "b"), owner.token(), HttpStatus.CREATED);
    JsonNode first =
        http.post(
            "/v1/learning/flashcards/next",
            Map.of("requestId", UUID.randomUUID(), "mode", "SPACED_REPETITION"),
            owner.token(),
            HttpStatus.OK);
    try (ConfigurableApplicationContext second = secondInstance()) {
      FlashcardService flashcards = second.getBean(FlashcardService.class);
      var next =
          flashcards.next(
              new AccountPrincipal(owner.id(), ZoneOffset.UTC),
              new NextFlashcardRequest(UUID.randomUUID(), "SPACED_REPETITION"));
      assertThat(next.status()).isEqualTo("DELIVERED");
      assertThat(next.wordId().toString()).isNotEqualTo(first.get("wordId").asText());
      Set<String> words = new HashSet<>();
      words.add(first.get("wordId").asText());
      words.add(next.wordId().toString());
      assertThat(words).hasSize(2);
    }
  }

  private ConfigurableApplicationContext secondInstance() {
    return new SpringApplicationBuilder(AwordlaterApplication.class)
        .profiles("test")
        .run(
            "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
            "--spring.datasource.username=" + POSTGRES.getUsername(),
            "--spring.datasource.password=" + POSTGRES.getPassword(),
            "--awordlater.payment.mock.enabled=true",
            "--server.port=0");
  }
}
