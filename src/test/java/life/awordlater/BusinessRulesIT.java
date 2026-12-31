package life.awordlater;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class BusinessRulesIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper mapper;

  @Test
  void rejectsInvalidCredentialsAndWordPlanBoundaries() throws Exception {
    String password = "password1";
    mvc.perform(
            post("/v1/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    mapper.writeValueAsString(
                        Map.of("email", "not-an-email", "password", password, "zone", "UTC"))))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/v1/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    mapper.writeValueAsString(
                        Map.of(
                            "email",
                            UUID.randomUUID() + "@example.org",
                            "password",
                            "short",
                            "zone",
                            "UTC"))))
        .andExpect(status().isBadRequest());
    mvc.perform(post("/v1/register").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/v1/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    mapper.writeValueAsString(
                        life.awordlater.device.DeviceAuthFixtures.login(
                            UUID.randomUUID() + "@example.org",
                            password,
                            UUID.randomUUID().toString(),
                            "a".repeat(64)))))
        .andExpect(status().isUnauthorized());

    String token =
        mapper
            .readTree(
                mvc.perform(
                        post("/v1/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(
                                mapper.writeValueAsString(
                                    life.awordlater.device.DeviceAuthFixtures.register(
                                        UUID.randomUUID() + "@example.org", password))))
                    .andExpect(status().isCreated())
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get("token")
            .asText();

    mvc.perform(
            post("/v1/words")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .content(
                    mapper.writeValueAsString(
                        life.awordlater.word.VocabularyFixtures.payload("x".repeat(151), "anlam"))))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/v1/words")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .content(
                    mapper.writeValueAsString(
                        life.awordlater.word.VocabularyFixtures.payload(
                            "Eventually", "m".repeat(301)))))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/v1/words")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .content(
                    mapper.writeValueAsString(
                        Map.of(
                            "word",
                            "Eventually",
                            "sourceLanguage",
                            "en",
                            "targetLanguage",
                            "tr",
                            "meanings",
                            List.of(
                                Map.of(
                                    "meaning",
                                    "anlam",
                                    "sourceSynonyms",
                                    List.of("s".repeat(151))))))))
        .andExpect(status().isBadRequest());
    List<String> tooMany = new ArrayList<>();
    for (int index = 0; index < 41; index++) {
      tooMany.add("anlam" + index);
    }
    mvc.perform(
            post("/v1/words")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .content(
                    mapper.writeValueAsString(
                        Map.of(
                            "word",
                            "Eventually",
                            "sourceLanguage",
                            "en",
                            "targetLanguage",
                            "tr",
                            "meanings",
                            tooMany.stream().map(meaning -> Map.of("meaning", meaning)).toList()))))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/v1/words")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .content(
                    mapper.writeValueAsString(
                        life.awordlater.word.VocabularyFixtures.payload("Eventually", "anlam"))))
        .andExpect(status().isCreated());

    Instant start = Instant.now().plus(2, ChronoUnit.MINUTES);
    mvc.perform(
            put("/v1/plans/" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .content(
                    mapper.writeValueAsString(
                        Map.of("start", start.toString(), "minutes", 5, "count", 6))))
        .andExpect(status().isBadRequest());
    mvc.perform(
            put("/v1/plans/" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .content(
                    mapper.writeValueAsString(
                        Map.of(
                            "start",
                            Instant.now().minus(1, ChronoUnit.HOURS).toString(),
                            "minutes",
                            12,
                            "count",
                            1))))
        .andExpect(status().isBadRequest());
  }
}
