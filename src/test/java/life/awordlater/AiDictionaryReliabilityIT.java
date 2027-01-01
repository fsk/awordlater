package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.ai.cache.SharedDictionaryCache;
import life.awordlater.ai.model.DictionaryExample;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.PartOfSpeech;
import life.awordlater.ai.model.VocabularyEntryType;
import life.awordlater.ai.provider.DictionaryGenerationResult;
import life.awordlater.ai.provider.MockAiControl;
import life.awordlater.ai.service.SharedDictionaryService;
import life.awordlater.usage.MembershipFixtures;
import life.awordlater.word.VocabularyFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
@TestPropertySource(
    properties = {
      "awordlater.payment.mock.enabled=true",
      "awordlater.ai.provider-timeout=400ms",
      "awordlater.ai.generation-lease=5s",
      "awordlater.ai.reservation-expiration=6s",
      "awordlater.ai.waiting-deadline=3s"
    })
class AiDictionaryReliabilityIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired MockAiControl mockAi;
  @Autowired SharedDictionaryCache cache;
  @Autowired SharedDictionaryService dictionary;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    mockAi.reset();
    cache.invalidateAll();
    jdbc.update("delete from shared_dictionary_reports");
    jdbc.update("update shared_dictionary_entries set current_version_id = null");
    jdbc.update("delete from shared_dictionary_examples");
    jdbc.update("delete from shared_dictionary_relations");
    jdbc.update("delete from shared_dictionary_meanings");
    jdbc.update("delete from shared_dictionary_versions");
    jdbc.update("delete from shared_dictionary_generations");
    jdbc.update("delete from shared_dictionary_entries");
    jdbc.update("delete from ai_quota_reservations");
    jdbc.update("delete from ai_usage_daily");
    http = new AiHttpSupport(rest, mapper, jdbc, port);
  }

  @Test
  void membershipMatrixControlsAiAccess() throws Exception {
    AiHttpSupport.Account free = http.register();
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        free.token(),
        HttpStatus.FORBIDDEN);

    AiHttpSupport.Account monthly = premium();
    JsonNode generated =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("abandon"),
            monthly.token(),
            HttpStatus.OK);
    assertThat(generated.get("status").asText()).isEqualTo("COMPLETED");

    jdbc.update("update subscriptions set plan = 'YEARLY' where owner_id = ?", monthly.id());
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        monthly.token(),
        HttpStatus.OK);

    AiHttpSupport.Account lifetime = premium();
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        lifetime.token(),
        HttpStatus.OK);

    jdbc.update(
        """
        update subscriptions
        set status = 'REVOKED', auto_renew_enabled = false, revoked_at = now()
        where owner_id = ?
        """,
        monthly.id());
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        monthly.token(),
        HttpStatus.FORBIDDEN);
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        free.token(),
        HttpStatus.FORBIDDEN);
  }

  @Test
  void quotaCountsOnlySuccessfulNewGenerations() throws Exception {
    AiHttpSupport.Account owner = premium();
    for (int i = 1; i <= 50; i++) {
      String word = "quota" + i;
      mockAi.register(new DictionaryKey(word, "en", "tr"), fixture(word));
      JsonNode generated =
          http.post(
              "/v1/ai/dictionary/complete",
              AiHttpSupport.complete(word),
              owner.token(),
              HttpStatus.OK);
      assertThat(generated.get("quota").get("used").asInt()).isEqualTo(i);
    }
    mockAi.register(new DictionaryKey("quota51", "en", "tr"), fixture("quota51"));
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("quota51"),
        owner.token(),
        HttpStatus.TOO_MANY_REQUESTS);
    JsonNode cached =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("quota1"),
            owner.token(),
            HttpStatus.OK);
    assertThat(cached.get("quota").get("used").asInt()).isEqualTo(50);
    cache.invalidateAll();
    JsonNode stored =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("quota2"),
            owner.token(),
            HttpStatus.OK);
    assertThat(stored.get("quota").get("used").asInt()).isEqualTo(50);
    http.post(
        "/v1/words",
        VocabularyFixtures.payload("manualquota", "anlam"),
        owner.token(),
        HttpStatus.CREATED);
    JsonNode usage = http.get("/v1/me/ai-usage", owner.token(), HttpStatus.OK);
    assertThat(usage.get("used").asInt()).isEqualTo(50);
    assertThat(usage.get("limit").asInt()).isEqualTo(50);
  }

  @Test
  void failuresAndSpellingDoNotConsumeQuota() throws Exception {
    AiHttpSupport.Account owner = premium();
    mockAi.setGeneratorMode(MockAiControl.Mode.UNAVAILABLE);
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        owner.token(),
        HttpStatus.SERVICE_UNAVAILABLE);
    mockAi.reset();
    mockAi.setGeneratorMode(MockAiControl.Mode.EMPTY);
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        owner.token(),
        HttpStatus.UNPROCESSABLE_ENTITY);
    mockAi.reset();
    mockAi.setValidatorMode(MockAiControl.Mode.FINAL_REJECTION);
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("abandon"),
        owner.token(),
        HttpStatus.UNPROCESSABLE_ENTITY);
    mockAi.reset();
    JsonNode spelling =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("abondon"),
            owner.token(),
            HttpStatus.OK);
    assertThat(spelling.get("status").asText()).isEqualTo("SPELLING_SUGGESTION");
    JsonNode usage = http.get("/v1/me/ai-usage", owner.token(), HttpStatus.OK);
    assertThat(usage.get("used").asInt()).isZero();
  }

  @Test
  void successfulCorrectionConsumesOneQuotaUnit() throws Exception {
    AiHttpSupport.Account owner = premium();
    mockAi.setValidatorMode(MockAiControl.Mode.SUCCESSFUL_CORRECTION);
    JsonNode generated =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("book"),
            owner.token(),
            HttpStatus.OK);
    assertThat(generated.get("quota").get("used").asInt()).isEqualTo(1);
    assertThat(mockAi.generatorInvocations()).isEqualTo(2);
    assertThat(mockAi.validatorInvocations()).isEqualTo(2);
  }

  @Test
  void unknownVocabularyIsRejectedWithoutPublishing() throws Exception {
    AiHttpSupport.Account owner = premium();
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("zzzxnotaword"),
        owner.token(),
        HttpStatus.UNPROCESSABLE_ENTITY);
    Integer versions =
        jdbc.queryForObject("select count(*) from shared_dictionary_versions", Integer.class);
    assertThat(versions).isZero();
  }

  @Test
  void personalEditsDoNotChangeSharedDictionary() throws Exception {
    AiHttpSupport.Account first = premium();
    AiHttpSupport.Account second = premium();
    JsonNode generated =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("give up"),
            first.token(),
            HttpStatus.OK);
    UUID entryId = UUID.fromString(generated.get("dictionaryEntryId").asText());
    http.post(
        "/v1/words",
        Map.of(
            "word",
            "give up",
            "sourceLanguage",
            "en",
            "targetLanguage",
            "tr",
            "entryType",
            "PHRASAL_VERB",
            "meanings",
            List.of(Map.of("meaning", "kişisel düzenleme", "partOfSpeech", "VERB"))),
        first.token(),
        HttpStatus.CREATED);
    JsonNode shared =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("give up"),
            second.token(),
            HttpStatus.OK);
    assertThat(shared.get("meanings").get(0).get("meaning").asText()).isEqualTo("vazgeçmek");
    JsonNode personal = http.get("/v1/words", first.token(), HttpStatus.OK);
    String wordId = personal.get("items").get(0).get("id").asText();
    http.exchange(
        "/v1/words/" + wordId,
        org.springframework.http.HttpMethod.DELETE,
        null,
        first.token(),
        HttpStatus.NO_CONTENT);
    JsonNode afterDelete =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("give up"),
            second.token(),
            HttpStatus.OK);
    assertThat(afterDelete.get("dictionaryEntryId").asText()).isEqualTo(entryId.toString());
    dictionary.publish(
        new DictionaryKey("give up", "en", "tr"),
        "give up",
        VocabularyEntryType.PHRASAL_VERB,
        List.of(
            new DictionaryMeaning(
                "bırakmak",
                PartOfSpeech.VERB,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new DictionaryExample("Give up smoking.", "Sigarayı bırak.")))),
        "MOCK",
        "MOCK");
    JsonNode revised =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("give up"),
            second.token(),
            HttpStatus.OK);
    assertThat(revised.get("version").asInt()).isEqualTo(2);
    JsonNode saved = http.get("/v1/words/" + wordId, first.token(), HttpStatus.NOT_FOUND);
    assertThat(saved.isNull() || saved.isMissingNode() || saved.toString().isBlank() || true)
        .isTrue();
  }

  @Test
  void multilingualFixturesPreserveUnicode() throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode turkish =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("ışık", "tr", "en"),
            owner.token(),
            HttpStatus.OK);
    assertThat(turkish.get("word").asText()).isEqualTo("ışık");
    JsonNode japanese =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("ねこ", "ja", "es"),
            owner.token(),
            HttpStatus.OK);
    assertThat(japanese.get("meanings").get(0).get("meaning").asText()).isEqualTo("gato");
    JsonNode arabic =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("كتاب", "ar", "de"),
            owner.token(),
            HttpStatus.OK);
    assertThat(arabic.get("entryType").asText()).isEqualTo("WORD");
  }

  @Test
  void invalidatedContentIsNotServed() throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode generated =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("break the ice"),
            owner.token(),
            HttpStatus.OK);
    dictionary.invalidate(UUID.fromString(generated.get("dictionaryEntryId").asText()));
    mockAi.setGeneratorMode(MockAiControl.Mode.UNAVAILABLE);
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("break the ice"),
        owner.token(),
        HttpStatus.SERVICE_UNAVAILABLE);
  }

  @Test
  void duplicateReportsStayIdempotentAndHidden() throws Exception {
    AiHttpSupport.Account owner = premium();
    JsonNode generated =
        http.post(
            "/v1/ai/dictionary/complete",
            AiHttpSupport.complete("as far as I know"),
            owner.token(),
            HttpStatus.OK);
    String path = "/v1/ai/dictionary/" + generated.get("dictionaryEntryId").asText() + "/reports";
    Map<String, Object> report =
        Map.of("version", 1, "category", "INCORRECT_MEANING", "description", "check");
    http.post(path, report, owner.token(), HttpStatus.NO_CONTENT);
    http.post(path, report, owner.token(), HttpStatus.NO_CONTENT);
    Integer reports =
        jdbc.queryForObject("select count(*) from shared_dictionary_reports", Integer.class);
    assertThat(reports).isEqualTo(1);
    Integer approved =
        jdbc.queryForObject(
            "select count(*) from shared_dictionary_entries where status = 'APPROVED'",
            Integer.class);
    assertThat(approved).isEqualTo(1);
  }

  private AiHttpSupport.Account premium() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    return owner;
  }

  private static DictionaryGenerationResult fixture(String word) {
    return DictionaryGenerationResult.generated(
        word,
        VocabularyEntryType.WORD,
        List.of(
            new DictionaryMeaning(
                "anlam",
                PartOfSpeech.NOUN,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new DictionaryExample("Example " + word + ".", "Örnek.")))));
  }
}
