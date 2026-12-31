package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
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
@Import(OptimisticLockingIT.WordLoadBarrierConfiguration.class)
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
  @Autowired WordLoadBarrier wordLoadBarrier;

  @Test
  void independentTransactionsKeepTheWinnerAndRollBackTheStaleUpdate() throws Exception {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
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
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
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
                        post("/v2/register")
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
                                Map.of("word", "Eventually", "meanings", List.of("Sonunda")))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());
    UUID wordId = UUID.fromString(created.get("id").asText());
    var pool = Executors.newFixedThreadPool(2);
    wordLoadBarrier.arm();
    MvcResult left;
    MvcResult right;
    try {
      Future<MvcResult> first = pool.submit(() -> updateWord(token, wordId, "Winner", "Kazanan"));
      Future<MvcResult> second = pool.submit(() -> updateWord(token, wordId, "Loser", "Kaybeden"));
      left = first.get(10, TimeUnit.SECONDS);
      right = second.get(10, TimeUnit.SECONDS);
    } finally {
      wordLoadBarrier.disarm();
      pool.shutdownNow();
    }
    List<Integer> statuses =
        List.of(left.getResponse().getStatus(), right.getResponse().getStatus());
    assertThat(statuses.stream().filter(status -> status == 200).count()).isEqualTo(1);
    assertThat(statuses.stream().filter(status -> status == 409).count()).isEqualTo(1);
    MvcResult conflict = left.getResponse().getStatus() == 409 ? left : right;
    MvcResult success = left.getResponse().getStatus() == 200 ? left : right;
    assertThat(conflict.getResponse().getContentAsString()).isNullOrEmpty();
    assertThat(conflict.getResponse().getHeader("X-Trace-Id")).isNotBlank();
    assertThat(success.getResponse().getHeader("X-Trace-Id")).isNotBlank();

    String persisted =
        jdbc.queryForObject("select word from words where id = ?", String.class, wordId);
    String winner = left.getResponse().getStatus() == 200 ? "Winner" : "Loser";
    assertThat(persisted).isEqualTo(winner);
    Integer meanings =
        jdbc.queryForObject(
            "select count(*) from word_meanings where word_id = ?", Integer.class, wordId);
    assertThat(meanings).isEqualTo(1);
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

  @TestConfiguration
  static class WordLoadBarrierConfiguration {
    @Bean
    WordLoadBarrier wordLoadBarrier() {
      return new WordLoadBarrier();
    }
  }

  static final class WordLoadBarrier implements BeanPostProcessor {
    private final AtomicReference<CyclicBarrier> barrier = new AtomicReference<>();

    void arm() {
      barrier.set(new CyclicBarrier(2));
    }

    void disarm() {
      barrier.set(null);
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
      if (!(bean instanceof WordRepository repository)) {
        return bean;
      }
      return Proxy.newProxyInstance(
          WordRepository.class.getClassLoader(),
          new Class<?>[] {WordRepository.class},
          (proxy, method, args) -> {
            try {
              Object result = method.invoke(repository, args);
              CyclicBarrier current = barrier.get();
              if (current != null && "findByIdAndOwnerId".equals(method.getName())) {
                current.await(10, TimeUnit.SECONDS);
              }
              return result;
            } catch (InvocationTargetException exception) {
              Throwable cause = exception.getCause();
              throw cause == null ? exception : cause;
            }
          });
    }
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
