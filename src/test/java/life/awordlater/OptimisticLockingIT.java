package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@org.springframework.test.context.ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(
    properties = "awordlater.payment.mock.enabled=true")
class OptimisticLockingIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired TransactionTemplate transactions;
  @Autowired AccountRepository accounts;
  @Autowired WordRepository words;
  @Autowired JdbcTemplate jdbc;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper mapper;

  @Test
  void independentTransactionsKeepTheWinnerAndRollBackTheStaleUpdate() throws Exception {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
    UUID wordId =
        transactions.execute(
            status ->
                words
                    .save(WordEntity.create(owner.id(), "Eventually", "eventually", "en", "tr"))
                    .getId());

    CountDownLatch bothLoaded = new CountDownLatch(2);
    CountDownLatch winnerCommitted = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(2);
    try {
      Future<String> winner =
          pool.submit(
              () ->
                  transactions.execute(
                      status -> {
                        WordEntity entity = loadInitialized(wordId);
                        bothLoaded.countDown();
                        await(bothLoaded);
                        entity.replaceIdentity("Winner", "winner", "en", "tr");
                        words.saveAndFlush(entity);
                        winnerCommitted.countDown();
                        return entity.getWord();
                      }));
      Future<Boolean> loser =
          pool.submit(
              () -> {
                try {
                  transactions.executeWithoutResult(
                      status -> {
                        WordEntity entity = loadInitialized(wordId);
                        bothLoaded.countDown();
                        await(bothLoaded);
                        await(winnerCommitted);
                        entity.replaceIdentity("Loser", "loser", "en", "tr");
                        words.saveAndFlush(entity);
                      });
                  return false;
                } catch (RuntimeException exception) {
                  if (isOptimisticLock(exception)) {
                    return true;
                  }
                  throw exception;
                }
              });
      assertThat(winner.get(10, TimeUnit.SECONDS)).isEqualTo("Winner");
      assertThat(loser.get(10, TimeUnit.SECONDS)).isTrue();
    } finally {
      pool.shutdownNow();
    }

    WordEntity persisted = transactions.execute(status -> loadInitialized(wordId));
    assertThat(persisted.getWord()).isEqualTo("Winner");
    assertThat(persisted.getWord()).isEqualTo("Winner");
  }

  @Test
  void staleDetachedUpdateFailsOptimisticLock() {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
    UUID wordId =
        transactions.execute(
            status ->
                words
                    .save(WordEntity.create(owner.id(), "Eventually", "eventually", "en", "tr"))
                    .getId());
    WordEntity stale = transactions.execute(status -> loadInitialized(wordId));
    transactions.executeWithoutResult(
        status -> loadInitialized(wordId).replaceIdentity("Winner", "winner", "en", "tr"));

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status -> {
                      stale.replaceIdentity("Loser", "loser", "en", "tr");
                      words.saveAndFlush(stale);
                    }))
        .matches(OptimisticLockingIT::isOptimisticLock);

    WordEntity persisted = transactions.execute(status -> loadInitialized(wordId));
    assertThat(persisted.getWord()).isEqualTo("Winner");
  }

  @Test
  void concurrentHttpUpdatesSerializeOnTheAccountLock() throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    String token =
        mapper
            .readTree(
                mvc.perform(
                        post("/v1/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(
                                mapper.writeValueAsString(
                                    life.awordlater.device.DeviceAuthFixtures.register(
                                        email, password))))
                    .andExpect(status().isCreated())
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get("token")
            .asText();
    JsonNode created =
        mapper.readTree(
            mvc.perform(
                    post("/v1/words")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(
                            mapper.writeValueAsString(
                                life.awordlater.word.VocabularyFixtures.payload(
                                    "Eventually", "Sonunda"))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());
    UUID wordId = UUID.fromString(created.get("id").asText());
    var pool = Executors.newFixedThreadPool(2);
    MvcResult left;
    MvcResult right;
    try {
      Future<MvcResult> first = pool.submit(() -> updateWord(token, wordId, "Winner", "Kazanan"));
      Future<MvcResult> second = pool.submit(() -> updateWord(token, wordId, "Loser", "Kaybeden"));
      left = first.get(10, TimeUnit.SECONDS);
      right = second.get(10, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
    List<Integer> statuses =
        List.of(left.getResponse().getStatus(), right.getResponse().getStatus());
    assertThat(statuses).containsExactlyInAnyOrder(200, 200);
    assertThat(left.getResponse().getHeader("X-Trace-Id")).isNotBlank();
    assertThat(right.getResponse().getHeader("X-Trace-Id")).isNotBlank();

    String persisted =
        jdbc.queryForObject("select word from words where id = ?", String.class, wordId);
    assertThat(persisted).isIn("Winner", "Loser");
    Integer meanings =
        jdbc.queryForObject(
            "select count(*) from word_senses where word_id = ?", Integer.class, wordId);
    assertThat(meanings).isEqualTo(1);
  }

  private MvcResult updateWord(String token, UUID wordId, String word, String meaning)
      throws Exception {
    return mvc.perform(
            put("/v1/words/" + wordId)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .content(
                    mapper.writeValueAsString(
                        life.awordlater.word.VocabularyFixtures.payload(word, meaning))))
        .andReturn();
  }

  private WordEntity loadInitialized(UUID wordId) {
    return words.findById(wordId).orElseThrow();
  }

  private static boolean isOptimisticLock(Throwable throwable) {
    Throwable current = throwable;
    while (current != null) {
      if (current instanceof OptimisticLockingFailureException
          || current instanceof ObjectOptimisticLockingFailureException) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("latch timeout");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(exception);
    }
  }
}
