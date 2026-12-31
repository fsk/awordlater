package life.awordlater.plan.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.mapper.PlanMapper;
import life.awordlater.plan.repository.PlanRepository;
import life.awordlater.shared.configuration.properties.PlanProperties;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.service.VocabularyQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PlanScheduleRulesTest {

  private static final Instant NOW = Instant.parse("2026-12-27T18:00:00Z");
  private static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID CLIENT_PLAN_ID =
      UUID.fromString("22222222-2222-2222-2222-222222222222");

  @Mock AccountLockService accountLocks;
  @Mock PlanRepository plans;
  @Mock VocabularyQueryService vocabulary;
  @Mock EntitlementService entitlements;
  @Mock UsageService usage;
  @Mock PlanMapper planMapper;
  @Mock ReminderPlanner planner;

  private PlanService service;
  private AccountPrincipal account;

  @BeforeEach
  void setUp() {
    service =
        new PlanService(
            accountLocks,
            plans,
            vocabulary,
            entitlements,
            usage,
            planMapper,
            planner,
            Clock.fixed(NOW, ZoneOffset.UTC),
            new PlanProperties(1440, Duration.ofSeconds(5), Duration.ofDays(1)));
    account = new AccountPrincipal(ACCOUNT_ID, ZoneId.of("UTC"));
    when(plans.findByOwnerIdAndClientPlanId(ACCOUNT_ID, CLIENT_PLAN_ID))
        .thenReturn(Optional.empty());
  }

  @Test
  void rejectsStartOlderThanGracePeriod() {
    assertValidation(new PlanRequest(NOW.minusSeconds(6), 12, 10));
  }

  @Test
  void rejectsCountGreaterThanMinutes() {
    assertValidation(new PlanRequest(NOW.plusSeconds(60), 5, 6));
  }

  @Test
  void rejectsStartBeyondHorizon() {
    assertValidation(new PlanRequest(NOW.plus(Duration.ofDays(1)).plusSeconds(1), 12, 10));
  }

  private void assertValidation(PlanRequest request) {
    assertThatThrownBy(() -> service.createOrReplay(account, CLIENT_PLAN_ID, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.VALIDATION_ERROR);
  }
}
