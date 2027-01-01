package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import life.awordlater.ai.dto.request.DictionaryCompleteRequest;
import life.awordlater.ai.provider.MockAiControl;
import life.awordlater.ai.service.AiDictionaryService;
import life.awordlater.device.DeviceAuthFixtures;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.MembershipFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
class AiMultiInstanceIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired MockAiControl mockAi;

  @Test
  void secondInstanceReadsPublishedDictionaryWithoutANewGeneration() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    JsonNode registered =
        mapper.readTree(
            exchange(
                    "/v1/register",
                    DeviceAuthFixtures.register(email, password),
                    null,
                    HttpStatus.CREATED)
                .getBody());
    UUID ownerId =
        jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    MembershipFixtures.grantMonthlyPremium(jdbc, ownerId);
    mockAi.reset();
    exchange(
        "/v1/ai/dictionary/complete",
        Map.of("word", "abandon", "sourceLanguage", "en", "targetLanguage", "tr"),
        registered.get("token").asText(),
        HttpStatus.OK);
    int firstInvocations = mockAi.generatorInvocations();
    try (ConfigurableApplicationContext second =
        new SpringApplicationBuilder(AwordlaterApplication.class)
            .profiles("test")
            .run(
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--awordlater.payment.mock.enabled=true",
                "--server.port=0")) {
      AiDictionaryService service = second.getBean(AiDictionaryService.class);
      MockAiControl secondControl = second.getBean(MockAiControl.class);
      secondControl.reset();
      var response =
          service.complete(
              new AccountPrincipal(ownerId, ZoneOffset.UTC),
              new DictionaryCompleteRequest("abandon", "en", "tr", null, null));
      assertThat(response.status()).isEqualTo("COMPLETED");
      assertThat(secondControl.generatorInvocations()).isZero();
      assertThat(mockAi.generatorInvocations()).isEqualTo(firstInvocations);
    }
  }

  private ResponseEntity<String> exchange(
      String path, Object body, String token, HttpStatus expected) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    if (token != null) {
      headers.setBearerAuth(token);
    }
    ResponseEntity<String> response =
        rest.exchange(
            "http://127.0.0.1:" + port + path,
            HttpMethod.POST,
            new HttpEntity<>(body, headers),
            String.class);
    assertThat(response.getStatusCode()).isEqualTo(expected);
    return response;
  }
}
