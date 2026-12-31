package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.UUID;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionService;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.VocabularyFixtures;
import life.awordlater.word.dto.request.VocabularyWordRequest;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.VocabularyService;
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
@Import(FixedClockConfiguration.class)
class MembershipIntegrationIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired UsageService usage;
  @Autowired VocabularyService words;
  @Autowired WordRepository wordRows;
  @Autowired PlanService plans;
  @Autowired EntitlementService entitlements;
  @Autowired SubscriptionService subscriptions;

  @Test
  void newAccountIsFreeAndMePremiumFollowsEntitlement() {
    AccountPrincipal account = free();
    var snapshot = entitlements.resolve(account.id());
    var me = usage.currentUsage(account);
    assertThat(snapshot.isPremium()).isFalse();
    assertThat(me.premium()).isFalse();
    assertThat(me.zone()).isEqualTo(account.zone().getId());
    assertThat(me.used().additions()).isZero();
    assertThat(me.used().reminders()).isZero();
  }

  @Test
  void freeWordLimitIsTenAndPremiumDoesNotResetExistingUsage() {
    AccountPrincipal account = free();
    LocalDate day = usage.currentUsage(account).day();
    for (int index = 0; index < 10; index++) {
      words.add(account, word("free-" + index));
    }
    assertThatThrownBy(() -> words.add(account, word("eleventh")))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), day)).isEqualTo(10);

    subscriptions.purchase(account.id(), "prem-" + account.id(), SubscriptionPlan.MONTHLY);
    assertThat(entitlements.resolve(account.id()).isPremium()).isTrue();
    assertThat(usage.currentUsage(account).premium()).isTrue();
    words.add(account, word("premium"));
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), day)).isEqualTo(11);

    subscriptions.refundFull(
        account.id(), SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, account.id()));
    assertThat(entitlements.resolve(account.id()).isPremium()).isFalse();
    assertThat(usage.currentUsage(account).premium()).isFalse();
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), day)).isEqualTo(11);
    assertThatThrownBy(() -> words.add(account, word("after-downgrade")))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);
  }

  @Test
  void upgradeAfterSevenFreeAdditionsPreservesTheOriginalCount() {
    AccountPrincipal account = free();
    LocalDate day = usage.currentUsage(account).day();
    for (int index = 0; index < 7; index++) {
      words.add(account, word("keep-" + index));
    }
    subscriptions.purchase(account.id(), "up-" + account.id(), SubscriptionPlan.MONTHLY);
    words.add(account, word("paid"));
    subscriptions.refundFull(
        account.id(), SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, account.id()));
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), day)).isEqualTo(8);
    assertThat(usage.currentUsage(account).used().additions()).isEqualTo(8);
  }

  @Test
  void premiumPlanReplayAfterDowngradeDoesNotChargeAgain() {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
    QuotaFixtures.createWord(transactions, wordRows, account.id());
    UUID clientPlanId = UUID.randomUUID();
    PlanRequest request = new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 12);
    var created = plans.createOrReplay(account, clientPlanId, request);
    LocalDate day = usage.currentUsage(account).day();
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), day)).isEqualTo(12);

    subscriptions.refundFull(
        account.id(), SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, account.id()));
    assertThat(entitlements.resolve(account.id()).isPremium()).isFalse();
    var replayed = plans.createOrReplay(account, clientPlanId, request);
    assertThat(replayed).isEqualTo(created);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), day)).isEqualTo(12);
  }

  @Test
  void fixturePremiumCoverageGrantsMePremium() {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, jdbc, "Europe/Istanbul", true);
    assertThat(entitlements.resolve(account.id()).isPremium()).isTrue();
    assertThat(usage.currentUsage(account).premium()).isTrue();
    assertThat(usage.currentUsage(account).zone()).isEqualTo("Europe/Istanbul");
  }

  private AccountPrincipal free() {
    return QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
  }

  private static VocabularyWordRequest word(String value) {
    return VocabularyFixtures.word(value);
  }
}
