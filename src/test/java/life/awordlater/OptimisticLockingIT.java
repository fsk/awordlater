package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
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
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", true);
    UUID wordId =
        transactions.execute(
            status ->
                words
                    .save(
                        WordEntity.builder()
                            .ownerId(owner.id())
                            .word("Eventually")
                            .language("en")
                            .meanings(List.of("Sonunda"))
                            .synonyms(null)
                            .build())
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
                        entity.updateContent("Winner", "en", List.of("Kazanan"), null);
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
                        entity.updateContent("Loser", "en", List.of("Kaybeden"), null);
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
    assertThat(persisted.getMeanings()).containsExactly("Kazanan");
  }

  @Test
  void staleDetachedUpdateFailsOptimisticLock() {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", true);
    UUID wordId =
        transactions.execute(
            status ->
                words
                    .save(
                        WordEntity.builder()
                            .ownerId(owner.id())
                            .word("Eventually")
                            .language("en")
                            .meanings(List.of("Sonunda"))
                            .synonyms(null)
                            .build())
                    .getId());
    WordEntity stale = transactions.execute(status -> loadInitialized(wordId));
    transactions.executeWithoutResult(
        status -> loadInitialized(wordId).updateContent("Winner", "en", List.of("Kazanan"), null));

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status -> {
                      stale.updateContent("Loser", "en", List.of("Kaybeden"), null);
                      words.saveAndFlush(stale);
                    }))
        .matches(OptimisticLockingIT::isOptimisticLock);

    WordEntity persisted = transactions.execute(status -> loadInitialized(wordId));
    assertThat(persisted.getWord()).isEqualTo("Winner");
  }

  @Test
  void httpUpdateReturnsConflictWhenVersionIsStale() throws Exception {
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
                                    Map.of("email", email, "password", password, "zone", "UTC"))))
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
                                Map.of("word", "Eventually", "meanings", List.of("Sonunda")))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());
    UUID wordId = UUID.fromString(created.get("id").asText());
    var pool = Executors.newFixedThreadPool(2);
    boolean sawConflict = false;
    try {
      for (int attempt = 0; attempt < 20 && !sawConflict; attempt++) {
        Future<MvcResult> first = pool.submit(() -> updateWord(token, wordId, "Winner", "Kazanan"));
        Future<MvcResult> second =
            pool.submit(() -> updateWord(token, wordId, "Loser", "Kaybeden"));
        MvcResult left = first.get(10, TimeUnit.SECONDS);
        MvcResult right = second.get(10, TimeUnit.SECONDS);
        assertThat(List.of(left.getResponse().getStatus(), right.getResponse().getStatus()))
            .contains(200);
        assertThat(List.of(left.getResponse().getStatus(), right.getResponse().getStatus()))
            .allMatch(status -> status == 200 || status == 409);
        for (MvcResult result : List.of(left, right)) {
          if (result.getResponse().getStatus() == 409) {
            sawConflict = true;
            assertThat(result.getResponse().getContentAsString()).isNullOrEmpty();
            assertThat(result.getResponse().getHeader("X-Trace-Id")).isNotBlank();
          }
        }
      }
    } finally {
      pool.shutdownNow();
    }
    assertThat(sawConflict).isTrue();

    String persisted =
        jdbc.queryForObject("select word from words where id = ?", String.class, wordId);
    assertThat(persisted).isIn("Winner", "Loser");
  }

  private MvcResult updateWord(String token, UUID wordId, String word, String meaning)
      throws Exception {
    return mvc.perform(
            put("/v1/words/" + wordId)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token)
                .content(
                    mapper.writeValueAsString(Map.of("word", word, "meanings", List.of(meaning)))))
        .andReturn();
  }

  private WordEntity loadInitialized(UUID wordId) {
    WordEntity entity = words.findById(wordId).orElseThrow();
    entity.getMeanings();
    initialize(entity, "synonyms");
    return entity;
  }

  private static void initialize(WordEntity entity, String fieldName) {
    try {
      var field = WordEntity.class.getDeclaredField(fieldName);
      field.setAccessible(true);
      org.hibernate.Hibernate.initialize(field.get(entity));
    } catch (ReflectiveOperationException exception) {
      throw new IllegalStateException(exception);
    }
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
