package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.plan.entity.PlanEntity;
import life.awordlater.plan.repository.PlanRepository;
import life.awordlater.usage.repository.UsageDailyRepository;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class PersistenceIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;

  @Autowired WordRepository words;

  @Autowired PlanRepository plans;

  @Autowired UsageDailyRepository usage;

  @Autowired TransactionTemplate transactions;

  @Test
  void persistsOrderedWordCollectionsAndNullSynonyms() {
    UUID ownerId =
        transactions.execute(
            status ->
                accounts
                    .save(
                        AccountEntity.builder()
                            .email(UUID.randomUUID() + "@example.org")
                            .passwordHash("hash")
                            .timeZone("UTC")
                            .premium(false)
                            .build())
                    .getId());

    UUID wordId =
        transactions.execute(
            status ->
                words
                    .save(
                        WordEntity.builder()
                            .ownerId(ownerId)
                            .word("Eventually")
                            .language(null)
                            .meanings(List.of("Sonunda", "Nihayetinde"))
                            .synonyms(null)
                            .build())
                    .getId());

    transactions.executeWithoutResult(
        status -> {
          WordEntity loaded = words.findById(wordId).orElseThrow();
          assertThat(loaded.getMeanings()).containsExactly("Sonunda", "Nihayetinde");
          assertThat(loaded.getSynonyms()).isNull();
        });
  }

  @Test
  void planEventsKeepWordIdsWithoutWordForeignKey() {
    UUID ownerId =
        transactions.execute(
            status ->
                accounts
                    .save(
                        AccountEntity.builder()
                            .email(UUID.randomUUID() + "@example.org")
                            .passwordHash("hash")
                            .timeZone("UTC")
                            .premium(false)
                            .build())
                    .getId());
    UUID missingWord = UUID.randomUUID();
    UUID clientPlanId = UUID.randomUUID();

    transactions.executeWithoutResult(
        status -> {
          PlanEntity plan =
              PlanEntity.builder()
                  .ownerId(ownerId)
                  .clientPlanId(clientPlanId)
                  .startAt(Instant.parse("2030-01-01T08:00:00Z"))
                  .minutes(12)
                  .reminderCount(1)
                  .build();
          plan.addEvent(missingWord, Instant.parse("2030-01-01T08:01:00Z"), 0);
          plans.save(plan);
        });

    transactions.executeWithoutResult(
        status -> {
          PlanEntity loaded =
              plans.findByOwnerIdAndClientPlanId(ownerId, clientPlanId).orElseThrow();
          assertThat(loaded.getEvents()).hasSize(1);
          assertThat(loaded.getEvents().getFirst().getWordId()).isEqualTo(missingWord);
        });
  }

  @Test
  void uniqueClientPlanIdIsEnforced() {
    UUID ownerId =
        transactions.execute(
            status ->
                accounts
                    .save(
                        AccountEntity.builder()
                            .email(UUID.randomUUID() + "@example.org")
                            .passwordHash("hash")
                            .timeZone("UTC")
                            .premium(false)
                            .build())
                    .getId());
    UUID clientPlanId = UUID.randomUUID();
    transactions.executeWithoutResult(
        status ->
            plans.save(
                PlanEntity.builder()
                    .ownerId(ownerId)
                    .clientPlanId(clientPlanId)
                    .startAt(Instant.parse("2030-01-01T08:00:00Z"))
                    .minutes(12)
                    .reminderCount(1)
                    .build()));

    assertThatThrownBy(
            () ->
                transactions.executeWithoutResult(
                    status ->
                        plans.saveAndFlush(
                            PlanEntity.builder()
                                .ownerId(ownerId)
                                .clientPlanId(clientPlanId)
                                .startAt(Instant.parse("2030-01-01T08:00:00Z"))
                                .minutes(12)
                                .reminderCount(1)
                                .build())))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void concurrentUsageChargesRespectDailyLimit() throws Exception {
    UUID ownerId =
        transactions.execute(
            status ->
                accounts
                    .save(
                        AccountEntity.builder()
                            .email(UUID.randomUUID() + "@example.org")
                            .passwordHash("hash")
                            .timeZone("UTC")
                            .premium(false)
                            .build())
                    .getId());
    LocalDate day = LocalDate.parse("2026-12-27");
    Instant now = Instant.parse("2026-12-27T12:00:00Z");

    try (var pool = Executors.newFixedThreadPool(5)) {
      List<Callable<Integer>> tasks =
          java.util.stream.IntStream.range(0, 14)
              .mapToObj(
                  index ->
                      (Callable<Integer>)
                          () ->
                              transactions.execute(
                                  status -> usage.charge(ownerId, day, 1, 0, false, 10, now)))
              .toList();
      int successes = 0;
      for (Future<Integer> future : pool.invokeAll(tasks)) {
        successes += future.get();
      }
      assertThat(successes).isEqualTo(10);
    }

    var row = usage.findByOwnerIdAndUsageDate(ownerId, day).orElseThrow();
    assertThat(row.getAdditionCount()).isEqualTo(10);
  }
}
