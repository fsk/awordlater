package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionService;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.dto.request.WordRequest;
import life.awordlater.word.service.WordService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
@Import(MutableClockConfiguration.class)
class MembershipEvaluationTimeIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired UsageService usage;
  @Autowired WordService words;
  @Autowired EntitlementService entitlements;
  @Autowired SubscriptionService subscriptions;
  @Autowired AccountLockService accountLocks;
  @Autowired MutableClockConfiguration.MutableClock clock;

  @BeforeEach
  void resetClock() {
    clock.setInstant(Instant.parse("2026-01-15T12:00:00Z"));
  }

  @Test
  void premiumExpirationAtLocalMidnightUsesTheSameEvaluationInstant() {
    clock.setInstant(Instant.parse("2026-01-31T20:59:00Z"));
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, "Europe/Istanbul", false);
    subscriptions.purchase(account.id(), "mid-" + account.id(), SubscriptionPlan.MONTHLY);
    Instant expiry =
        jdbc.queryForObject(
            "select expires_at from subscriptions where owner_id = ?",
            (rs, row) -> rs.getTimestamp(1).toInstant(),
            account.id());
    clock.setInstant(expiry.minusSeconds(1));
    assertThat(entitlements.resolve(account.id(), expiry.minusSeconds(1)).isPremium()).isTrue();
    assertThat(usage.currentUsage(account).premium()).isTrue();
    clock.setInstant(expiry);
    assertThat(entitlements.resolve(account.id(), expiry).isPremium()).isFalse();
    assertThat(usage.currentUsage(account).premium()).isFalse();
    assertThat(usage.currentUsage(account).day())
        .isEqualTo(LocalDate.ofInstant(expiry, account.zone()));
  }

  @Test
  void graceExpirationAtLocalMidnightEndsPremiumOnTheSharedInstant() {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, "Europe/Istanbul", false);
    subscriptions.purchase(account.id(), "gr-" + account.id(), SubscriptionPlan.MONTHLY);
    Instant expiry =
        jdbc.queryForObject(
            "select expires_at from subscriptions where owner_id = ?",
            (rs, row) -> rs.getTimestamp(1).toInstant(),
            account.id());
    clock.setInstant(expiry);
    subscriptions.failRenewal(account.id());
    Instant graceEnd = expiry.plusSeconds(72 * 60 * 60);
    clock.setInstant(graceEnd.minusSeconds(1));
    assertThat(usage.currentUsage(account).premium()).isTrue();
    clock.setInstant(graceEnd);
    assertThat(entitlements.resolve(account.id(), graceEnd).isPremium()).isFalse();
    assertThat(usage.currentUsage(account).premium()).isFalse();
  }

  @Test
  void usageDayIsCapturedAfterTheAccountLockWhenMidnightPassesDuringTheWait() throws Exception {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    clock.setInstant(Instant.parse("2026-01-15T23:59:50Z"));
    CountDownLatch locked = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<?> holder =
          pool.submit(
              () ->
                  transactions.executeWithoutResult(
                      status -> {
                        accountLocks.lockRequired(account.id());
                        locked.countDown();
                        await(release);
                      }));
      assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
      Future<?> writer =
          pool.submit(
              () -> {
                words.add(account, new WordRequest("after-lock", List.of("anlam"), null, null));
              });
      clock.setInstant(Instant.parse("2026-01-16T00:00:05Z"));
      release.countDown();
      holder.get(10, TimeUnit.SECONDS);
      writer.get(10, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), LocalDate.parse("2026-01-15")))
        .isZero();
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), LocalDate.parse("2026-01-16")))
        .isEqualTo(1);
    assertThat(usage.currentUsage(account).day()).isEqualTo(LocalDate.parse("2026-01-16"));
    assertThat(usage.currentUsage(account).premium()).isFalse();
  }

  @Test
  void utcMonthAndYearBoundariesShareMembershipAndUsageDay() {
    AccountPrincipal utc = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    clock.setInstant(Instant.parse("2026-01-31T23:59:59Z"));
    assertThat(usage.currentUsage(utc).day()).isEqualTo(LocalDate.parse("2026-01-31"));
    clock.setInstant(Instant.parse("2026-02-01T00:00:00Z"));
    assertThat(usage.currentUsage(utc).day()).isEqualTo(LocalDate.parse("2026-02-01"));
    assertThat(usage.currentUsage(utc).premium())
        .isEqualTo(entitlements.resolve(utc.id(), clock.instant()).isPremium());

    AccountPrincipal istanbul =
        QuotaFixtures.createAccount(transactions, accounts, "Europe/Istanbul", false);
    clock.setInstant(Instant.parse("2026-12-31T20:59:59Z"));
    assertThat(usage.currentUsage(istanbul).day()).isEqualTo(LocalDate.parse("2026-12-31"));
    clock.setInstant(Instant.parse("2026-12-31T21:00:00Z"));
    assertThat(usage.currentUsage(istanbul).day()).isEqualTo(LocalDate.parse("2027-01-01"));
    assertThat(usage.currentUsage(istanbul).zone()).isEqualTo("Europe/Istanbul");
  }

  @Test
  void dstTransitionKeepsTheAccountLocalUsageDate() {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, "America/New_York", false);
    clock.setInstant(Instant.parse("2026-03-08T06:59:59Z"));
    assertThat(usage.currentUsage(account).day()).isEqualTo(LocalDate.parse("2026-03-08"));
    clock.setInstant(Instant.parse("2026-03-08T07:00:00Z"));
    assertThat(usage.currentUsage(account).day()).isEqualTo(LocalDate.parse("2026-03-08"));
    clock.setInstant(Instant.parse("2026-03-09T03:59:59Z"));
    assertThat(usage.currentUsage(account).day()).isEqualTo(LocalDate.parse("2026-03-08"));
    clock.setInstant(Instant.parse("2026-03-09T04:00:00Z"));
    assertThat(usage.currentUsage(account).day()).isEqualTo(LocalDate.parse("2026-03-09"));
    assertThat(usage.currentUsage(account).premium())
        .isEqualTo(entitlements.resolve(account.id(), clock.instant()).isPremium());
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("lock holder timed out");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(exception);
    }
  }
}
