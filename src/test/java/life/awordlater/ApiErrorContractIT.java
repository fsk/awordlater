package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@Import(ApiErrorContractIT.ProbeConfiguration.class)
class ApiErrorContractIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;

  @Test
  void preservesEmptyErrorBodiesAndStatusCodes() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    String token = register(email, password);

    assertEmpty(
        postJson(
            "/v1/register",
            life.awordlater.device.DeviceAuthFixtures.register(email, password),
            null),
        409);
    assertEmpty(
        mvc.perform(post("/v1/register").contentType(MediaType.APPLICATION_JSON).content("{"))
            .andReturn(),
        400);
    assertEmpty(
        mvc.perform(
                post("/v1/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            Map.of("email", "not-an-email", "password", password, "zone", "UTC"))))
            .andReturn(),
        400);
    assertEmpty(
        mvc.perform(
                post("/v1/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            Map.of(
                                "email",
                                UUID.randomUUID() + "@example.org",
                                "password",
                                password,
                                "zone",
                                "Not/AZone"))))
            .andReturn(),
        400);
    assertEmpty(
        mvc.perform(post("/v1/register").contentType(MediaType.APPLICATION_JSON)).andReturn(), 400);
    assertEmpty(
        mvc.perform(
                post("/v1/words")
                    .contentType(MediaType.TEXT_PLAIN)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .content("nope"))
            .andReturn(),
        415);
    assertEmpty(
        mvc.perform(delete("/v1/words").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
            .andReturn(),
        405);
    assertEmpty(mvc.perform(get("/v1/words")).andReturn(), 401);
    assertEmpty(
        mvc.perform(get("/v1/words").header(HttpHeaders.AUTHORIZATION, "Bearer invalid"))
            .andReturn(),
        401);
    assertEmpty(
        mvc.perform(
                get("/v1/words/" + UUID.randomUUID()).header("Authorization", "Bearer " + token))
            .andReturn(),
        404);

    String other = register("x" + email, password);
    JsonNode word =
        read(
            mvc.perform(
                    post("/v1/words")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .content(
                            mapper.writeValueAsString(
                                life.awordlater.word.VocabularyFixtures.payload(
                                    "Eventually", "Sonunda"))))
                .andExpect(status().isCreated())
                .andReturn());
    assertEmpty(
        mvc.perform(
                put("/v1/words/" + word.get("id").asText())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + other)
                    .content(
                        mapper.writeValueAsString(
                            life.awordlater.word.VocabularyFixtures.payload(
                                "Eventually", "Sonunda"))))
            .andReturn(),
        404);
    assertEmpty(
        mvc.perform(
                post("/v1/words")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .content(
                        mapper.writeValueAsString(
                            Map.of(
                                "word",
                                "x",
                                "sourceLanguage",
                                "en",
                                "targetLanguage",
                                "tr",
                                "meanings",
                                java.util.List.of()))))
            .andReturn(),
        400);
    assertEmpty(
        mvc.perform(
                put("/v1/words/not-a-uuid")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .content(
                        mapper.writeValueAsString(
                            life.awordlater.word.VocabularyFixtures.payload(
                                "Eventually", "Sonunda"))))
            .andReturn(),
        400);

    String emptyOwner = register(UUID.randomUUID() + "@example.org", password);
    Instant start = Instant.now().plus(2, ChronoUnit.MINUTES);
    assertEmpty(
        mvc.perform(
                put("/v1/plans/" + UUID.randomUUID())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + emptyOwner)
                    .content(
                        mapper.writeValueAsString(
                            Map.of("start", start.toString(), "minutes", 12, "count", 2))))
            .andReturn(),
        409);

    String planId = UUID.randomUUID().toString();
    mvc.perform(
            put("/v1/plans/" + planId)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .content(
                    mapper.writeValueAsString(
                        Map.of(
                            "start",
                            Instant.now().plus(2, ChronoUnit.MINUTES).toString(),
                            "minutes",
                            12,
                            "count",
                            1))))
        .andExpect(status().isOk());
    assertEmpty(
        mvc.perform(
                put("/v1/plans/" + planId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .content(
                        mapper.writeValueAsString(
                            Map.of(
                                "start",
                                Instant.now().plus(2, ChronoUnit.MINUTES).toString(),
                                "minutes",
                                12,
                                "count",
                                2))))
            .andReturn(),
        409);

    for (int i = 0; i < 9; i++) {
      mvc.perform(
              post("/v1/words")
                  .contentType(MediaType.APPLICATION_JSON)
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                  .content(
                      mapper.writeValueAsString(
                          life.awordlater.word.VocabularyFixtures.payload("w" + i, "anlam"))))
          .andExpect(status().isCreated());
    }
    assertEmpty(
        mvc.perform(
                post("/v1/words")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .content(
                        mapper.writeValueAsString(
                            life.awordlater.word.VocabularyFixtures.payload("limit", "anlam"))))
            .andReturn(),
        429);

    MvcResult unexpected =
        mvc.perform(
                get("/v1/probe/unexpected")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .header("X-Trace-Id", "trace-error-01"))
            .andReturn();
    assertEmpty(unexpected, 500);
    assertThat(unexpected.getResponse().getHeader("X-Trace-Id")).isEqualTo("trace-error-01");
    assertThat(unexpected.getResponse().getContentAsString())
        .doesNotContain("probe-secret")
        .doesNotContain("password");

    assertEmpty(
        mvc.perform(
                get("/v1/words")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .accept(MediaType.APPLICATION_XML))
            .andReturn(),
        406);
    assertEmpty(
        mvc.perform(get("/internal").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
            .andReturn(),
        403);
    assertEmpty(
        mvc.perform(get("/v1/missing-route").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
            .andReturn(),
        404);
    assertEmpty(
        mvc.perform(
                get("/v1/probe/json")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .accept(MediaType.APPLICATION_XML))
            .andReturn(),
        406);
    assertEmpty(
        mvc.perform(get("/v1/probe/header").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
            .andReturn(),
        400);
    assertEmpty(
        mvc.perform(get("/v1/probe/param").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
            .andReturn(),
        400);
    assertEmpty(
        mvc.perform(get("/v1/probe/upload").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
            .andReturn(),
        413);
    assertEmpty(
        mvc.perform(
                get("/v1/probe/return-invalid")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
            .andReturn(),
        500);

    jdbc.update("update sessions set expires_at = now() - interval '1 minute'");
    assertEmpty(
        mvc.perform(get("/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn(),
        401);
  }

  @Test
  void methodNotAllowedKeepsAllowHeader() throws Exception {
    String token = register(UUID.randomUUID() + "@example.org", UUID.randomUUID().toString());
    mvc.perform(delete("/v1/words").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
        .andExpect(status().isMethodNotAllowed())
        .andExpect(header().exists(HttpHeaders.ALLOW));
  }

  private String register(String email, String password) throws Exception {
    MvcResult result =
        mvc.perform(
                post("/v1/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            life.awordlater.device.DeviceAuthFixtures.register(email, password))))
            .andExpect(status().isCreated())
            .andExpect(header().exists("X-Trace-Id"))
            .andReturn();
    return read(result).get("token").asText();
  }

  private Map<String, String> credentials(String email, String password) {
    return Map.of("email", email, "password", password, "zone", "UTC");
  }

  private MvcResult postJson(String path, Object body, String token) throws Exception {
    var request =
        post(path).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
    if (token != null) {
      request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }
    return mvc.perform(request).andReturn();
  }

  private JsonNode read(MvcResult result) throws Exception {
    return mapper.readTree(result.getResponse().getContentAsString());
  }

  private static void assertEmpty(MvcResult result, int status) throws Exception {
    assertThat(result.getResponse().getStatus()).isEqualTo(status);
    assertThat(result.getResponse().getContentAsString()).isNullOrEmpty();
    assertThat(result.getResponse().getHeader("X-Trace-Id")).isNotBlank();
  }

  @TestConfiguration
  static class ProbeConfiguration {
    @Bean
    ProbeController probeController() {
      return new ProbeController();
    }
  }

  @Validated
  @RestController
  static class ProbeController {
    @GetMapping("/v1/probe/unexpected")
    void unexpected() {
      throw new IllegalStateException("probe-secret");
    }

    @GetMapping("/v1/probe/header")
    void missingHeader(@RequestHeader("X-Required-Probe") String header) {}

    @GetMapping("/v1/probe/param")
    void missingParam(@RequestParam("required") String required) {}

    @GetMapping("/v1/probe/upload")
    void upload() {
      throw new MaxUploadSizeExceededException(1);
    }

    @GetMapping(value = "/v1/probe/json", produces = MediaType.APPLICATION_JSON_VALUE)
    Map<String, String> json() {
      return Map.of("ok", "true");
    }

    @GetMapping("/v1/probe/return-invalid")
    @NotBlank
    String invalidReturn() {
      return "";
    }
  }
}
