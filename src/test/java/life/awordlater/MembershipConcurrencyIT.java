package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import life.awordlater.subscription.entity.SubscriptionPurchaseRequestEntity;
import life.awordlater.subscription.model.PurchaseRequest;
import life.awordlater.subscription.model.SubscriptionPlan;
import life.awordlater.subscription.provider.MockPaymentProvider;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.subscription.service.SubscriptionPurchaseRequestService;
import life.awordlater.subscription.service.SubscriptionService;
import life.awordlater.usage.QuotaFixtures;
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
class MembershipConcurrencyIT {

  private static final LocalDate DAY = LocalDate.parse("2026-12-27");

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired VocabularyService words;
  @Autowired WordRepository wordRows;
  @Autowired PlanService plans;
  @Autowired SubscriptionService subscriptions;
  @Autowired SubscriptionPurchaseRequestService purchaseRequests;
  @Autowired MockPaymentProvider mockPayments;
  @Autowired EntitlementService entitlements;

  @Test
  void nineFreeAdditionsThenConcurrentAddsDuringUpgradeMatchASerializedOutcome() throws Exception {
    AccountPrincipal account = free();
    for (int index = 0; index < 9; index++) {
      words.add(account, word("seed-" + index));
    }
    Outcome outcome =
        race(
            () -> {
              subscriptions.purchase(account.id(), "up-" + account.id(), SubscriptionPlan.MONTHLY);
              return "UPGRADED";
            },
            () -> addOutcome(account, "race-a"),
            () -> addOutcome(account, "race-b"));
    assertThat(outcome.unexpected()).isEmpty();
    int additions = QuotaFixtures.additionCount(jdbc, account.id(), DAY);
    int wordsPersisted = wordCount(account.id());
    assertThat(additions).isEqualTo(wordsPersisted);
    assertThat(additions).isBetween(10, 11);
    assertThat(occupyingCount(account.id())).isEqualTo(1);
    assertThat(entitlements.resolve(account.id()).isPremium()).isTrue();
    if (additions == 10) {
      assertThat(outcome.rejections()).isEqualTo(1);
      assertThat(outcome.successes()).isEqualTo(2);
    } else {
      assertThat(outcome.rejections()).isZero();
      assertThat(outcome.successes()).isEqualTo(3);
    }
  }

  @Test
  void refundVersusWordAdditionKeepsCountersAndCoverageConsistent() throws Exception {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
    for (int index = 0; index < 10; index++) {
      words.add(account, word("paid-" + index));
    }
    String payment = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, account.id());
    Outcome outcome =
        race(
            () -> {
              subscriptions.refundFull(account.id(), payment);
              return "REFUNDED";
            },
            () -> addOutcome(account, "after-ten"));
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(entitlements.resolve(account.id()).isPremium()).isFalse();
    int additions = QuotaFixtures.additionCount(jdbc, account.id(), DAY);
    if (outcome.successes() == 2) {
      assertThat(additions).isEqualTo(11);
    } else {
      assertThat(outcome.rejections()).isEqualTo(1);
      assertThat(additions).isEqualTo(10);
    }
    assertThat(wordCount(account.id())).isEqualTo(additions);
    assertThat(refundCount(account.id())).isEqualTo(1);
  }

  @Test
  void concurrentFreeAndPremiumWordAdditionsHonorTheirLimits() throws Exception {
    AccountPrincipal free = free();
    Outcome freeOutcome = raceMany(14, index -> () -> addOutcome(free, "free-" + index));
    assertThat(freeOutcome.unexpected()).isEmpty();
    assertThat(freeOutcome.successes()).isEqualTo(10);
    assertThat(freeOutcome.rejections()).isEqualTo(4);
    assertThat(QuotaFixtures.additionCount(jdbc, free.id(), DAY)).isEqualTo(10);

    AccountPrincipal premium =
        QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
    Outcome premiumOutcome = raceMany(14, index -> () -> addOutcome(premium, "prem-" + index));
    assertThat(premiumOutcome.unexpected()).isEmpty();
    assertThat(premiumOutcome.successes()).isEqualTo(14);
    assertThat(premiumOutcome.rejections()).isZero();
    assertThat(QuotaFixtures.additionCount(jdbc, premium.id(), DAY)).isEqualTo(14);
  }

  @Test
  void upgradeVersusPlanCreationAndIdenticalReplayStayIdempotent() throws Exception {
    AccountPrincipal account = free();
    QuotaFixtures.createWord(transactions, wordRows, account.id());
    UUID clientPlanId = UUID.randomUUID();
    PlanRequest request = new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 10);
    Outcome outcome =
        race(
            () -> {
              subscriptions.purchase(account.id(), "pl-" + account.id(), SubscriptionPlan.MONTHLY);
              return "UPGRADED";
            },
            () -> planOutcome(account, clientPlanId, request),
            () -> planOutcome(account, clientPlanId, request));
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(planCount(account.id())).isEqualTo(1);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(10);
    var replay = plans.createOrReplay(account, clientPlanId, request);
    assertThat(replay).hasSize(10);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(10);
  }

  @Test
  void cancelAutoRenewalVersusWordAdditionPreservesPaidCoverage() throws Exception {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
    Outcome outcome =
        race(
            () -> {
              subscriptions.cancelAutoRenewal(account.id());
              return "CANCELLED";
            },
            () -> addOutcome(account, "during-cancel"));
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(outcome.successes()).isEqualTo(2);
    assertThat(entitlements.resolve(account.id()).isPremium()).isTrue();
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(1);
    assertThat(wordCount(account.id())).isEqualTo(1);
  }

  @Test
  void simultaneousWordAndPlanCreationChargeIndependentCounters() throws Exception {
    AccountPrincipal account = free();
    QuotaFixtures.createWord(transactions, wordRows, account.id());
    UUID clientPlanId = UUID.randomUUID();
    PlanRequest request = new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 2);
    Outcome outcome =
        race(
            () -> addOutcome(account, "word-and-plan"),
            () -> planOutcome(account, clientPlanId, request));
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(outcome.successes()).isEqualTo(2);
    assertThat(QuotaFixtures.additionCount(jdbc, account.id(), DAY)).isEqualTo(1);
    assertThat(QuotaFixtures.reminderCount(jdbc, account.id(), DAY)).isEqualTo(2);
    assertThat(wordCount(account.id())).isEqualTo(2);
    assertThat(planCount(account.id())).isEqualTo(1);
  }

  @Test
  void membershipChangesOnDifferentAccountsDoNotSerializeEachOther() throws Exception {
    AccountPrincipal first = free();
    AccountPrincipal second = free();
    Outcome outcome =
        race(
            () -> {
              subscriptions.purchase(first.id(), "a-" + first.id(), SubscriptionPlan.MONTHLY);
              return "A";
            },
            () -> {
              subscriptions.purchase(second.id(), "b-" + second.id(), SubscriptionPlan.YEARLY);
              return "B";
            });
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(outcome.successes()).isEqualTo(2);
    assertThat(entitlements.resolve(first.id()).plan()).isEqualTo(SubscriptionPlan.MONTHLY);
    assertThat(entitlements.resolve(second.id()).plan()).isEqualTo(SubscriptionPlan.YEARLY);
  }

  @Test
  void refundVersusPlanCreationHonorsTheSerializedMembershipLimit() throws Exception {
    AccountPrincipal account =
        QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
    QuotaFixtures.createWord(transactions, wordRows, account.id());
    UUID clientPlanId = UUID.randomUUID();
    PlanRequest request = new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 12);
    String payment = SubscriptionPersistenceSupport.latestChargeTransactionId(jdbc, account.id());
    Outcome outcome =
        race(
            () -> {
              subscriptions.refundFull(account.id(), payment);
              return "REFUNDED";
            },
            () -> planOutcome(account, clientPlanId, request));
    assertThat(outcome.unexpected()).isEmpty();
    assertThat(entitlements.resolve(account.id()).isPremium()).isFalse();
    assertThat(refundCount(account.id())).isEqualTo(1);
    int reminders = QuotaFixtures.reminderCount(jdbc, account.id(), DAY);
    int plansPersisted = planCount(account.id());
    if (plansPersisted == 1) {
      assertThat(outcome.rejections()).isZero();
      assertThat(reminders).isEqualTo(12);
    } else {
      assertThat(plansPersisted).isZero();
      assertThat(outcome.rejections()).isEqualTo(1);
      assertThat(reminders).isZero();
    }
  }

  @Test
  void purchaseRecoveryVersusWordAdditionDoesNotGrantASecondFreeAllowance() throws Exception {
    AccountPrincipal account = free();
    for (int index = 0; index < 10; index++) {
      words.add(account, word("pre-" + index));
    }
    String requestId = "rec-" + account.id();
    SubscriptionPurchaseRequestEntity reserved =
        purchaseRequests.reserve(
            new PurchaseRequest(account.id(), requestId, SubscriptionPlan.MONTHLY));
    purchaseRequests.claim(account.id(), requestId, reserved.getAttemptId());
    var event =
        mockPayments.purchase(
            new PurchaseRequest(account.id(), requestId, SubscriptionPlan.MONTHLY),
            reserved.getId(),
            reserved.getReservedAt());
    purchaseRequests.markCharged(account.id(), requestId, reserved.getAttemptId(), event);
    int charges = mockPayments.chargeCount();
    Outcome outcome =
        race(
            () -> {
              subscriptions.recoverPurchase(account.id(), requestId);
              return "RECOVERED";
            },
            () -> addOutcome(account, "during-recovery"));
    assertThat(mockPayments.chargeCount()).isEqualTo(charges);
    assertThat(outcome.unexpected()).isEmpty();
    int additions = QuotaFixtures.additionCount(jdbc, account.id(), DAY);
    assertThat(additions).isIn(10, 11);
    assertThat(wordCount(account.id())).isEqualTo(additions);
    assertThat(occupyingCount(account.id())).isEqualTo(1);
    assertThat(entitlements.resolve(account.id()).isPremium()).isTrue();
    Integer payments =
        jdbc.queryForObject(
            """
            select count(*) from subscription_transactions
            where owner_id = ? and event_type = 'PURCHASE_SUCCEEDED'
            """,
            Integer.class,
            account.id());
    assertThat(payments).isEqualTo(1);
  }

  @Test
  void revokeAndLifetimeActivationVersusWordAdditionStayWithinSerializedLimits() throws Exception {
    AccountPrincipal revoked =
        QuotaFixtures.createAccount(transactions, accounts, jdbc, "UTC", true);
    for (int index = 0; index < 10; index++) {
      words.add(revoked, word("rv-" + index));
    }
    Outcome revokeRace =
        race(
            () -> {
              subscriptions.revoke(revoked.id());
              return "REVOKED";
            },
            () -> addOutcome(revoked, "rv-extra"));
    assertThat(revokeRace.unexpected()).isEmpty();
    assertThat(entitlements.resolve(revoked.id()).isPremium()).isFalse();
    int revokedAdds = QuotaFixtures.additionCount(jdbc, revoked.id(), DAY);
    assertThat(revokedAdds).isIn(10, 11);
    assertThat(wordCount(revoked.id())).isEqualTo(revokedAdds);

    AccountPrincipal lifetime = free();
    for (int index = 0; index < 10; index++) {
      words.add(lifetime, word("lf-" + index));
    }
    Outcome lifetimeRace =
        race(
            () -> {
              subscriptions.purchase(
                  lifetime.id(), "lf-" + lifetime.id(), SubscriptionPlan.LIFETIME);
              return "LIFETIME";
            },
            () -> addOutcome(lifetime, "lf-extra"));
    assertThat(lifetimeRace.unexpected()).isEmpty();
    assertThat(entitlements.resolve(lifetime.id()).isPremium()).isTrue();
    int lifetimeAdds = QuotaFixtures.additionCount(jdbc, lifetime.id(), DAY);
    assertThat(lifetimeAdds).isIn(10, 11);
    assertThat(wordCount(lifetime.id())).isEqualTo(lifetimeAdds);
  }

  private String addOutcome(AccountPrincipal account, String value) {
    try {
      words.add(account, word(value));
      return "ADDED";
    } catch (BusinessException exception) {
      return exception.errorCode().name();
    }
  }

  private String planOutcome(AccountPrincipal account, UUID clientPlanId, PlanRequest request) {
    try {
      plans.createOrReplay(account, clientPlanId, request);
      return "PLANNED";
    } catch (BusinessException exception) {
      return exception.errorCode().name();
    }
  }

  private Outcome race(Callable<String>... tasks) throws Exception {
    return raceMany(tasks.length, index -> tasks[index]);
  }

  private Outcome raceMany(int workers, java.util.function.IntFunction<Callable<String>> factory)
      throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    CountDownLatch start = new CountDownLatch(1);
    try {
      List<Future<String>> futures = new java.util.ArrayList<>();
      for (int index = 0; index < workers; index++) {
        Callable<String> task = factory.apply(index);
        futures.add(
            pool.submit(
                () -> {
                  if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("start timeout");
                  }
                  try {
                    return task.call();
                  } catch (BusinessException exception) {
                    return exception.errorCode().name();
                  }
                }));
      }
      start.countDown();
      Outcome outcome = new Outcome();
      for (Future<String> future : futures) {
        outcome.add(future.get(30, TimeUnit.SECONDS));
      }
      return outcome;
    } finally {
      pool.shutdownNow();
      assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
  }

  private AccountPrincipal free() {
    return QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
  }

  private static VocabularyWordRequest word(String value) {
    return VocabularyFixtures.word(value);
  }

  private int wordCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ?", Integer.class, ownerId);
    return count == null ? 0 : count;
  }

  private int planCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from plans where owner_id = ?", Integer.class, ownerId);
    return count == null ? 0 : count;
  }

  private int occupyingCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscriptions
            where owner_id = ? and status in ('ACTIVE', 'GRACE_PERIOD')
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private int refundCount(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from subscription_transactions
            where owner_id = ? and event_type in ('REFUND_FULL', 'REFUND_PARTIAL')
            """,
            Integer.class,
            ownerId);
    return count == null ? 0 : count;
  }

  private static final class Outcome {
    private int successes;
    private int rejections;
    private final java.util.ArrayList<String> unexpected = new java.util.ArrayList<>();

    void add(String result) {
      if ("DAILY_LIMIT_EXCEEDED".equals(result) || "PLAN_IDEMPOTENCY_CONFLICT".equals(result)) {
        rejections++;
      } else if ("ADDED".equals(result)
          || "PLANNED".equals(result)
          || "UPGRADED".equals(result)
          || "REFUNDED".equals(result)
          || "CANCELLED".equals(result)
          || "REVOKED".equals(result)
          || "LIFETIME".equals(result)
          || "RECOVERED".equals(result)
          || "A".equals(result)
          || "B".equals(result)) {
        successes++;
      } else {
        unexpected.add(result);
      }
    }

    int successes() {
      return successes;
    }

    int rejections() {
      return rejections;
    }

    List<String> unexpected() {
      return unexpected;
    }
  }
}
