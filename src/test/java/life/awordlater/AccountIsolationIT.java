package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AccountIsolationIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;

  @Test
  void accountsCannotReadOrMutateEachOthersPrivateData() throws Exception {
    String password = UUID.randomUUID().toString();
    String tokenA = register("a-" + UUID.randomUUID() + "@example.org", password);
    String tokenB = register("b-" + UUID.randomUUID() + "@example.org", password);

    JsonNode wordA =
        read(
            mvc.perform(
                    post("/v1/words")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + tokenA)
                        .content(
                            mapper.writeValueAsString(
                                Map.of(
                                    "word",
                                    "Alpha",
                                    "meanings",
                                    List.of("Bir"),
                                    "synonyms",
                                    List.of("A")))))
                .andExpect(status().isCreated())
                .andReturn());
    JsonNode wordB =
        read(
            mvc.perform(
                    post("/v1/words")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + tokenB)
                        .content(
                            mapper.writeValueAsString(
                                Map.of("word", "Beta", "meanings", List.of("Iki")))))
                .andExpect(status().isCreated())
                .andReturn());

    JsonNode listA =
        read(mvc.perform(get("/v1/words").header("Authorization", "Bearer " + tokenA)).andReturn());
    JsonNode listB =
        read(mvc.perform(get("/v1/words").header("Authorization", "Bearer " + tokenB)).andReturn());
    assertThat(listA).hasSize(1);
    assertThat(listB).hasSize(1);
    assertThat(listA.get(0).get("id").asText()).isEqualTo(wordA.get("id").asText());
    assertThat(listB.get(0).get("content").get("synonyms").isNull()).isTrue();
    assertThat(wordA.get("content").fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder("word", "meanings", "synonyms", "language");
    assertThat(wordA.has("ownerId")).isFalse();
    assertThat(wordA.get("content").has("password")).isFalse();

    mvc.perform(
            put("/v1/words/" + wordB.get("id").asText())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + tokenA)
                .content(
                    mapper.writeValueAsString(
                        Map.of("word", "Hacked", "meanings", List.of("Hayir")))))
        .andExpect(status().isNotFound());
    mvc.perform(
            delete("/v1/words/" + wordB.get("id").asText())
                .header("Authorization", "Bearer " + tokenA))
        .andExpect(status().isNotFound());
    mvc.perform(
            put("/v1/words/" + wordA.get("id").asText())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + tokenB)
                .content(
                    mapper.writeValueAsString(
                        Map.of("word", "Hacked", "meanings", List.of("Hayir")))))
        .andExpect(status().isNotFound());

    JsonNode meA =
        read(mvc.perform(get("/v1/me").header("Authorization", "Bearer " + tokenA)).andReturn());
    JsonNode meB =
        read(mvc.perform(get("/v1/me").header("Authorization", "Bearer " + tokenB)).andReturn());
    assertThat(meA.get("used").get("additions").asInt()).isEqualTo(1);
    assertThat(meB.get("used").get("additions").asInt()).isEqualTo(1);
    assertThat(meA.fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder("premium", "day", "zone", "used");

    String clientPlanId = UUID.randomUUID().toString();
    Instant start = Instant.now().plus(2, ChronoUnit.MINUTES);
    Map<String, Object> plan = Map.of("start", start.toString(), "minutes", 12, "count", 1);
    JsonNode eventsA =
        read(
            mvc.perform(
                    put("/v1/plans/" + clientPlanId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + tokenA)
                        .content(mapper.writeValueAsString(plan)))
                .andExpect(status().isOk())
                .andReturn());
    JsonNode eventsB =
        read(
            mvc.perform(
                    put("/v1/plans/" + clientPlanId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + tokenB)
                        .content(mapper.writeValueAsString(plan)))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(eventsA).hasSize(1);
    assertThat(eventsB).hasSize(1);
    assertThat(eventsA.get(0).get("wordId").asText()).isEqualTo(wordA.get("id").asText());
    assertThat(eventsB.get(0).get("wordId").asText()).isEqualTo(wordB.get("id").asText());
    JsonNode replayA =
        read(
            mvc.perform(
                    put("/v1/plans/" + clientPlanId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + tokenA)
                        .content(mapper.writeValueAsString(plan)))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(replayA).isEqualTo(eventsA);

    mvc.perform(post("/v1/logout").header("Authorization", "Bearer " + tokenA))
        .andExpect(status().isNoContent());
    mvc.perform(get("/v1/me").header("Authorization", "Bearer " + tokenA))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/v1/me").header("Authorization", "Bearer " + tokenB))
        .andExpect(status().isOk());

    jdbc.update(
        "update sessions set expires_at = now() - interval '1 minute' where token_digest is not null");
    MvcResult expired =
        mvc.perform(get("/v1/words").header("Authorization", "Bearer " + tokenB)).andReturn();
    assertThat(expired.getResponse().getStatus()).isEqualTo(401);
    assertThat(expired.getResponse().getContentAsString()).isNullOrEmpty();
    assertThat(expired.getResponse().getHeader("X-Trace-Id")).isNotBlank();
  }

  private String register(String email, String password) throws Exception {
    MvcResult result =
        mvc.perform(
                post("/v2/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            life.awordlater.device.DeviceAuthFixtures.register(email, password))))
            .andExpect(status().isCreated())
            .andReturn();
    return mapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
  }

  private JsonNode read(MvcResult result) throws Exception {
    return mapper.readTree(result.getResponse().getContentAsString());
  }
}
