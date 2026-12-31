package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionService;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.VocabularyFixtures;
import life.awordlater.word.dto.request.VocabularyWordRequest;
import life.awordlater.word.service.VocabularyService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
class MembershipTimezoneIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired UsageService usage;
  @Autowired VocabularyService words;
  @Autowired EntitlementService entitlements;
  @Autowired SubscriptionService subscriptions;
  @Autowired MutableClockConfiguration.MutableClock clock;

  @ParameterizedTest
  @CsvSource({
    "Europe/Istanbul, 2026-12-27T21:30:00Z, 2026-12-28",
    "UTC, 2026-12-27T23:30:00Z, 2026-12-27",
    "America/New_York, 2026-12-28T04:30:00Z, 2026-12-27",
    "Europe/Berlin, 2026-12-27T23:30:00Z, 2026-12-28",
    "Asia/Tokyo, 2026-12-27T15:30:00Z, 2026-12-28"
  })
  void usageDayFollowsTheAccountZone(String zone, String instant, String expectedDay) {
    clock.setInstant(Instant.parse(instant));
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, zone, false);
    assertThat(usage.currentUsage(account).day()).isEqualTo(LocalDate.parse(expectedDay));
    words.add(account, word("zone"));
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), LocalDate.parse(expectedDay)))
        .isEqualTo(1);
  }

  @Test
  void localMidnightStartsANewFreeAllowanceWithoutResettingThePreviousDay() {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, "Europe/Istanbul", false);
    clock.setInstant(Instant.parse("2026-12-27T20:30:00Z"));
    for (int index = 0; index < 10; index++) {
      words.add(account, word("before-" + index));
    }
    clock.setInstant(Instant.parse("2026-12-27T21:00:00Z"));
    words.add(account, word("after-midnight"));
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), LocalDate.parse("2026-12-27")))
        .isEqualTo(10);
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), LocalDate.parse("2026-12-28")))
        .isEqualTo(1);
  }

  @Test
  void dstForwardAndBackwardKeepUsageOnTheLocalDate() {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, "America/New_York", false);
    clock.setInstant(Instant.parse("2026-03-08T06:30:00Z"));
    words.add(account, word("before-dst"));
    clock.setInstant(Instant.parse("2026-03-08T07:30:00Z"));
    words.add(account, word("after-dst"));
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), LocalDate.parse("2026-03-08")))
        .isEqualTo(2);

    clock.setInstant(Instant.parse("2026-11-01T05:30:00Z"));
    words.add(account, word("overlap-a"));
    clock.setInstant(Instant.parse("2026-11-01T06:30:00Z"));
    words.add(account, word("overlap-b"));
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), LocalDate.parse("2026-11-01")))
        .isEqualTo(2);
  }

  @Test
  void expirationAndGraceNearLocalMidnightFollowTheInjectedClock() {
    clock.setInstant(Instant.parse("2026-01-31T20:30:00Z"));
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, "Europe/Istanbul", false);
    subscriptions.purchase(account.id(), "tz-" + account.id(), SubscriptionPlan.MONTHLY);
    Instant expiry =
        jdbc.queryForObject(
            "select expires_at from subscriptions where owner_id = ?",
            (rs, row) -> rs.getTimestamp(1).toInstant(),
            account.id());
    clock.setInstant(expiry.minusSeconds(60));
    assertThat(entitlements.resolve(account.id()).isPremium()).isTrue();
    clock.setInstant(expiry);
    subscriptions.failRenewal(account.id());
    assertThat(entitlements.resolve(account.id()).isPremium()).isTrue();
    clock.setInstant(expiry.plusSeconds(72 * 60 * 60));
    assertThat(entitlements.resolve(account.id()).isPremium()).isFalse();
    words.add(account, word("expired"));
    assertThat(usage.currentUsage(account).premium()).isFalse();
  }

  @Test
  void leapDayAndYearBoundaryUseTheAccountLocalDate() {
    AccountPrincipal account = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    clock.setInstant(Instant.parse("2028-02-29T12:00:00Z"));
    assertThat(usage.currentUsage(account).day()).isEqualTo(LocalDate.parse("2028-02-29"));
    words.add(account, word("leap"));
    clock.setInstant(Instant.parse("2026-12-31T23:30:00Z"));
    AccountPrincipal istanbul =
        QuotaFixtures.createAccount(transactions, accounts, "Europe/Istanbul", false);
    assertThat(usage.currentUsage(istanbul).day()).isEqualTo(LocalDate.parse("2027-01-01"));
  }

  private static VocabularyWordRequest word(String value) {
    return VocabularyFixtures.word(value);
  }
}
