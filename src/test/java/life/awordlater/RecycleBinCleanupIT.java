package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.word.dto.request.SenseRequest;
import life.awordlater.word.dto.request.VocabularyWordRequest;
import life.awordlater.word.service.RecycleBinService;
import life.awordlater.word.service.VocabularyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
@Import(MutableClockConfiguration.class)
class RecycleBinCleanupIT {

  private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");
  private static final long RETENTION_SECONDS = 30L * 24 * 60 * 60;

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired VocabularyService vocabulary;
  @Autowired RecycleBinService recycleBin;
  @Autowired MutableClockConfiguration.MutableClock clock;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;

  @BeforeEach
  void resetClock() {
    clock.setInstant(NOW);
    jdbc.update("delete from words");
  }

  @Test
  void expiredEntriesAreRemovedOnlyAtOrAfterThirtyDays() {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    UUID wordId = addAndRecycle(owner, "abandon");

    clock.setInstant(NOW.plusSeconds(RETENTION_SECONDS - 1));
    assertThat(recycleBin.purgeExpired(10)).isZero();
    assertThat(wordCount(owner.id())).isEqualTo(1);

    clock.setInstant(NOW.plusSeconds(RETENTION_SECONDS));
    Instant deletedAt =
        jdbc.queryForObject("select deleted_at from words where id = ?", Instant.class, wordId);
    assertThat(recycleBin.purgeExpired(10))
        .as("deletedAt=%s cutoff=%s", deletedAt, clock.instant().minusSeconds(RETENTION_SECONDS))
        .isEqualTo(1);
    assertThat(wordCount(owner.id())).isZero();
    assertThat(wordId).isNotNull();
  }

  @Test
  void emptyBatchAndMultipleBatchesAreBounded() {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    assertThat(recycleBin.purgeExpired(10)).isZero();
    addAndRecycle(owner, "one");
    addAndRecycle(owner, "two");
    addAndRecycle(owner, "three");
    clock.setInstant(NOW.plusSeconds(RETENTION_SECONDS + 5));
    assertThat(recycleBin.purgeExpired(2)).isEqualTo(2);
    assertThat(recycleBin.purgeExpired(2)).isEqualTo(1);
    assertThat(wordCount(owner.id())).isZero();
  }

  @Test
  void restoredWordIsNotDeletedByCleanup() {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    UUID wordId = addAndRecycle(owner, "abandon");
    recycleBin.restore(owner, wordId);
    clock.setInstant(NOW.plusSeconds(RETENTION_SECONDS + 5));
    assertThat(recycleBin.purgeExpired(10)).isZero();
    assertThat(wordCount(owner.id())).isEqualTo(1);
  }

  @Test
  void concurrentCleanupAndRestoreNeverDeletesARestoredWord() throws Exception {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    UUID wordId = addAndRecycle(owner, "abandon");
    clock.setInstant(NOW.plusSeconds(RETENTION_SECONDS));
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<Integer> cleanup =
          pool.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return recycleBin.purgeExpired(10);
              });
      Future<Boolean> restore =
          pool.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                try {
                  recycleBin.restore(owner, wordId);
                  return true;
                } catch (BusinessException exception) {
                  return false;
                }
              });
      start.countDown();
      int purged = cleanup.get();
      boolean restored = restore.get();
      if (restored) {
        assertThat(wordCount(owner.id())).isEqualTo(1);
        Integer active =
            jdbc.queryForObject(
                "select count(*) from words where id = ? and deleted_at is null",
                Integer.class,
                wordId);
        assertThat(active).isEqualTo(1);
      } else {
        assertThat(purged).isEqualTo(1);
        assertThat(wordCount(owner.id())).isZero();
      }
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void concurrentCleanupWorkersDoNotProcessTheSameRowTwice() throws Exception {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    addAndRecycle(owner, "one");
    addAndRecycle(owner, "two");
    clock.setInstant(NOW.plusSeconds(RETENTION_SECONDS + 5));
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<Integer> first =
          pool.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return recycleBin.purgeExpired(10);
              });
      Future<Integer> second =
          pool.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return recycleBin.purgeExpired(10);
              });
      start.countDown();
      assertThat(first.get() + second.get()).isEqualTo(2);
      assertThat(wordCount(owner.id())).isZero();
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void cleanupRollsBackWhenPersistenceFails() {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    UUID wordId = addAndRecycle(owner, "abandon");
    clock.setInstant(NOW.plusSeconds(RETENTION_SECONDS + 5));
    jdbc.execute(
        """
        create or replace function fail_word_delete() returns trigger as $$
        begin
          raise exception 'forced cleanup failure';
        end;
        $$ language plpgsql
        """);
    jdbc.execute(
        """
        create trigger fail_word_delete
        before delete on words
        for each row execute function fail_word_delete()
        """);
    try {
      assertThatThrownBy(() -> recycleBin.purgeExpired(10)).isInstanceOf(RuntimeException.class);
      assertThat(wordCount(owner.id())).isEqualTo(1);
      Integer senses =
          jdbc.queryForObject(
              "select count(*) from word_senses where word_id = ?", Integer.class, wordId);
      assertThat(senses).isEqualTo(1);
    } finally {
      jdbc.execute("drop trigger if exists fail_word_delete on words");
      jdbc.execute("drop function if exists fail_word_delete()");
    }
  }

  private UUID addAndRecycle(AccountPrincipal owner, String word) {
    UUID wordId =
        vocabulary
            .add(
                owner,
                new VocabularyWordRequest(
                    word,
                    "en",
                    "tr",
                    List.of(
                        new SenseRequest(
                            "anlam", List.of(), List.of(), List.of(), List.of(), List.of()))))
            .id();
    recycleBin.recycle(owner, wordId);
    return wordId;
  }

  private int wordCount(UUID ownerId) {
    return jdbc.queryForObject(
        "select count(*) from words where owner_id = ?", Integer.class, ownerId);
  }
}
