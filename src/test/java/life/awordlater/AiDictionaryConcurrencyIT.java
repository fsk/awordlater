package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.ai.AiHttpSupport;
import life.awordlater.ai.provider.MockAiControl;
import life.awordlater.usage.MembershipFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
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
@TestPropertySource(
    properties = {
      "awordlater.payment.mock.enabled=true",
      "awordlater.ai.provider-timeout=1s",
      "awordlater.ai.generation-lease=6s",
      "awordlater.ai.reservation-expiration=8s",
      "awordlater.ai.waiting-deadline=6s",
      "awordlater.ai.polling-backoff=20ms"
    })
class AiDictionaryConcurrencyIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @LocalServerPort int port;
  @Autowired TestRestTemplate rest;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired MockAiControl mockAi;

  private AiHttpSupport http;

  @BeforeEach
  void setUp() {
    mockAi.reset();
    mockAi.setGeneratorLatency(java.time.Duration.ofMillis(150));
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
  void twentyRequestsFromTheSameUserShareOneGeneration() throws Exception {
    AiHttpSupport.Account owner = premium();
    List<Integer> statuses = fire(20, owner.token(), "abandon");
    assertThat(statuses.stream().filter(status -> status == 200).count()).isGreaterThanOrEqualTo(1);
    assertOneGeneration("abandon");
    assertThat(quotaUsed(owner.id())).isEqualTo(1);
  }

  @Test
  void twentyDifferentUsersShareOneGeneration() throws Exception {
    List<AiHttpSupport.Account> users = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      users.add(premium());
    }
    List<Integer> statuses = fireUsers(users, "book");
    assertThat(statuses.stream().filter(status -> status == 200).count()).isGreaterThanOrEqualTo(1);
    assertOneGeneration("book");
    int charged = 0;
    for (AiHttpSupport.Account user : users) {
      charged += quotaUsed(user.id());
    }
    assertThat(charged).isEqualTo(1);
  }

  @Test
  void oneHundredDifferentUsersShareOneGeneration() throws Exception {
    List<AiHttpSupport.Account> users = new ArrayList<>();
    for (int i = 0; i < 100; i++) {
      users.add(premium());
    }
    fireUsers(users, "give up");
    assertOneGeneration("give up");
    Integer charged =
        jdbc.queryForObject(
            "select coalesce(sum(successful_count),0) from ai_usage_daily", Integer.class);
    assertThat(charged).isEqualTo(1);
  }

  @Test
  void differentLanguagePairsGenerateIndependently() throws Exception {
    AiHttpSupport.Account owner = premium();
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("color", "en", "tr"),
        owner.token(),
        HttpStatus.OK);
    http.post(
        "/v1/ai/dictionary/complete",
        AiHttpSupport.complete("colour", "en-GB", "tr"),
        owner.token(),
        HttpStatus.OK);
    Integer entries =
        jdbc.queryForObject("select count(*) from shared_dictionary_entries", Integer.class);
    assertThat(entries).isEqualTo(2);
    assertThat(quotaUsed(owner.id())).isEqualTo(2);
  }

  @Test
  void remainingQuotaOfOneAllowsOnlyOneNewWord() throws Exception {
    AiHttpSupport.Account owner = premium();
    jdbc.update(
        """
        insert into ai_usage_daily(owner_id, usage_date, successful_count, created_at, updated_at)
        values (?, current_date, 49, now(), now())
        """,
        owner.id());
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    Future<Integer> first = pool.submit(() -> completeStatus(start, owner.token(), "abandon"));
    Future<Integer> second = pool.submit(() -> completeStatus(start, owner.token(), "book"));
    start.countDown();
    List<Integer> statuses =
        List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
    pool.shutdownNow();
    assertThat(statuses).contains(200);
    assertThat(quotaUsed(owner.id())).isEqualTo(50);
  }

  private List<Integer> fire(int count, String token, String word) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(count);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Integer>> futures = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      futures.add(pool.submit(() -> completeStatus(start, token, word)));
    }
    start.countDown();
    List<Integer> statuses = new ArrayList<>();
    for (Future<Integer> future : futures) {
      statuses.add(future.get(15, TimeUnit.SECONDS));
    }
    pool.shutdownNow();
    return statuses;
  }

  private List<Integer> fireUsers(List<AiHttpSupport.Account> users, String word) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(Math.min(users.size(), 32));
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Integer>> futures = new ArrayList<>();
    for (AiHttpSupport.Account user : users) {
      futures.add(pool.submit(() -> completeStatus(start, user.token(), word)));
    }
    start.countDown();
    List<Integer> statuses = new ArrayList<>();
    for (Future<Integer> future : futures) {
      statuses.add(future.get(20, TimeUnit.SECONDS));
    }
    pool.shutdownNow();
    return statuses;
  }

  private int completeStatus(CountDownLatch start, String token, String word) {
    try {
      start.await(5, TimeUnit.SECONDS);
      ResponseEntity<String> response =
          http.exchange(
              "/v1/ai/dictionary/complete",
              org.springframework.http.HttpMethod.POST,
              AiHttpSupport.complete(word),
              token,
              HttpStatus.OK);
      return response.getStatusCode().value();
    } catch (AssertionError error) {
      return 409;
    } catch (Exception exception) {
      throw new IllegalStateException(exception);
    }
  }

  private void assertOneGeneration(String word) {
    Integer versions =
        jdbc.queryForObject(
            """
            select count(*) from shared_dictionary_versions v
            join shared_dictionary_entries e on e.id = v.dictionary_entry_id
            where e.normalized_word = ?
            """,
            Integer.class,
            word);
    assertThat(versions).isEqualTo(1);
    assertThat(mockAi.generatorInvocations()).isEqualTo(1);
    assertThat(mockAi.validatorInvocations()).isEqualTo(1);
  }

  private int quotaUsed(UUID ownerId) {
    Integer used =
        jdbc.queryForObject(
            "select coalesce(sum(successful_count),0) from ai_usage_daily where owner_id = ?",
            Integer.class,
            ownerId);
    return used == null ? 0 : used;
  }

  private AiHttpSupport.Account premium() throws Exception {
    AiHttpSupport.Account owner = http.register();
    MembershipFixtures.grantMonthlyPremium(jdbc, owner.id());
    return owner;
  }
}
