package life.awordlater.plan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.dto.response.ReminderEventResponse;
import life.awordlater.plan.entity.PlanEntity;
import life.awordlater.plan.entity.PlanEventEntity;
import life.awordlater.plan.mapper.PlanMapper;
import life.awordlater.plan.repository.PlanRepository;
import life.awordlater.shared.configuration.properties.PlanProperties;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.MembershipEvaluation;
import life.awordlater.subscription.model.MembershipLimits;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.model.UsageLimit;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.service.VocabularyQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PlanServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");
  private static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID CLIENT_PLAN_ID =
      UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final UUID WORD_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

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
  }

  @Test
  void acceptsStartAtGraceAndHorizonBoundaries() {
    stubSuccessfulCreate();

    service.createOrReplay(account, CLIENT_PLAN_ID, new PlanRequest(NOW.minusSeconds(5), 12, 1));
    service.createOrReplay(
        account,
        UUID.fromString("44444444-4444-4444-4444-444444444444"),
        new PlanRequest(NOW.plus(Duration.ofDays(1)), 12, 1));

    verify(plans, org.mockito.Mockito.times(2)).saveAndFlush(any());
  }

  @Test
  void rejectsStartBeyondGraceAndHorizon() {
    when(plans.findByOwnerIdAndClientPlanId(ACCOUNT_ID, CLIENT_PLAN_ID))
        .thenReturn(Optional.empty());

    assertValidation(new PlanRequest(NOW.minusSeconds(6), 12, 1));
    assertValidation(new PlanRequest(NOW.plus(Duration.ofDays(1)).plusSeconds(1), 12, 1));
  }

  @Test
  void rejectsCountGreaterThanMinutesAndMinutesAboveMaximum() {
    when(plans.findByOwnerIdAndClientPlanId(ACCOUNT_ID, CLIENT_PLAN_ID))
        .thenReturn(Optional.empty());

    assertValidation(new PlanRequest(NOW.plusSeconds(60), 5, 6));
    assertValidation(new PlanRequest(NOW.plusSeconds(60), 1441, 1));
  }

  @Test
  void acceptsCountEqualToDuration() {
    stubSuccessfulCreate();

    service.createOrReplay(account, CLIENT_PLAN_ID, new PlanRequest(NOW.plusSeconds(60), 5, 5));

    verify(planner).plan(any(), eq(5), eq(5), any(), any());
  }

  @Test
  void acceptsMinutesEqualToMaximum() {
    stubSuccessfulCreate();

    service.createOrReplay(account, CLIENT_PLAN_ID, new PlanRequest(NOW.plusSeconds(60), 1440, 1));

    verify(planner).plan(any(), eq(1440), eq(1), any(), any());
  }

  @Test
  void successfulCreateLocksChargesAndReturnsPersistedEvents() {
    stubSuccessfulCreate();
    Instant start = NOW.plusSeconds(60);

    List<ReminderEventResponse> events =
        service.createOrReplay(account, CLIENT_PLAN_ID, new PlanRequest(start, 12, 1));

    assertThat(events).containsExactly(new ReminderEventResponse(NOW.plusSeconds(60), WORD_ID));
    verify(accountLocks).lockRequired(ACCOUNT_ID);
    verify(usage).chargeReminders(eq(account), any(), any());
    verify(plans).saveAndFlush(any());
  }

  @Test
  void emptyDictionaryIsRejectedAfterScheduleValidation() {
    when(plans.findByOwnerIdAndClientPlanId(ACCOUNT_ID, CLIENT_PLAN_ID))
        .thenReturn(Optional.empty());
    when(entitlements.evaluate(eq(ACCOUNT_ID), any()))
        .thenReturn(new MembershipEvaluation(ACCOUNT_ID, NOW, freeSnapshot()));
    when(vocabulary.eligiblePlanWordIds(eq(ACCOUNT_ID), any())).thenReturn(List.of());

    assertThatThrownBy(
            () ->
                service.createOrReplay(
                    account, CLIENT_PLAN_ID, new PlanRequest(NOW.plusSeconds(60), 12, 1)))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.EMPTY_DICTIONARY);
    verify(usage, never()).chargeReminders(any(), any(), any());
  }

  @Test
  void matchingReplayReturnsStoredEventsWithoutCharging() {
    Instant start = NOW.plusSeconds(60).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    PlanEntity existing =
        PlanEntity.builder()
            .ownerId(ACCOUNT_ID)
            .clientPlanId(CLIENT_PLAN_ID)
            .startAt(start)
            .minutes(12)
            .reminderCount(1)
            .build();
    existing.addEvent(WORD_ID, start, 0);
    when(plans.findByOwnerIdAndClientPlanId(ACCOUNT_ID, CLIENT_PLAN_ID))
        .thenReturn(Optional.of(existing));
    when(planMapper.toResponses(existing.getEvents()))
        .thenReturn(List.of(new ReminderEventResponse(start, WORD_ID)));

    List<ReminderEventResponse> events =
        service.createOrReplay(account, CLIENT_PLAN_ID, new PlanRequest(start, 12, 1));

    assertThat(events).containsExactly(new ReminderEventResponse(start, WORD_ID));
    verify(usage, never()).chargeReminders(any(), any(), any());
    verify(vocabulary, never()).eligiblePlanWordIds(any(), any());
  }

  @Test
  void replayAfterSchedulingWindowStillReturnsStoredPlan() {
    Instant storedStart = NOW.minus(Duration.ofDays(2));
    PlanEntity existing =
        PlanEntity.builder()
            .ownerId(ACCOUNT_ID)
            .clientPlanId(CLIENT_PLAN_ID)
            .startAt(storedStart)
            .minutes(12)
            .reminderCount(1)
            .build();
    when(plans.findByOwnerIdAndClientPlanId(ACCOUNT_ID, CLIENT_PLAN_ID))
        .thenReturn(Optional.of(existing));
    when(planMapper.toResponses(existing.getEvents())).thenReturn(List.of());

    service.createOrReplay(account, CLIENT_PLAN_ID, new PlanRequest(storedStart, 12, 1));

    verify(usage, never()).chargeReminders(any(), any(), any());
  }

  @Test
  void sameClientIdWithDifferentPayloadConflicts() {
    Instant start = NOW.plusSeconds(60);
    PlanEntity existing =
        PlanEntity.builder()
            .ownerId(ACCOUNT_ID)
            .clientPlanId(CLIENT_PLAN_ID)
            .startAt(start.truncatedTo(java.time.temporal.ChronoUnit.MICROS))
            .minutes(12)
            .reminderCount(1)
            .build();
    when(plans.findByOwnerIdAndClientPlanId(ACCOUNT_ID, CLIENT_PLAN_ID))
        .thenReturn(Optional.of(existing));

    assertThatThrownBy(
            () -> service.createOrReplay(account, CLIENT_PLAN_ID, new PlanRequest(start, 12, 2)))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.PLAN_IDEMPOTENCY_CONFLICT);
  }

  @Test
  void timestampPrecisionIsNormalizedBeforeReplayComparison() {
    Instant stored = Instant.parse("2026-12-27T12:01:00.123456Z");
    Instant requestStart = Instant.parse("2026-12-27T12:01:00.123456789Z");
    PlanEntity existing =
        PlanEntity.builder()
            .ownerId(ACCOUNT_ID)
            .clientPlanId(CLIENT_PLAN_ID)
            .startAt(stored)
            .minutes(12)
            .reminderCount(1)
            .build();
    when(plans.findByOwnerIdAndClientPlanId(ACCOUNT_ID, CLIENT_PLAN_ID))
        .thenReturn(Optional.of(existing));
    when(planMapper.toResponses(existing.getEvents())).thenReturn(List.of());

    service.createOrReplay(account, CLIENT_PLAN_ID, new PlanRequest(requestStart, 12, 1));

    verify(usage, never()).chargeReminders(any(), any(), any());
  }

  private void stubSuccessfulCreate() {
    when(plans.findByOwnerIdAndClientPlanId(eq(ACCOUNT_ID), any())).thenReturn(Optional.empty());
    when(entitlements.evaluate(eq(ACCOUNT_ID), any()))
        .thenReturn(new MembershipEvaluation(ACCOUNT_ID, NOW, freeSnapshot()));
    when(vocabulary.eligiblePlanWordIds(eq(ACCOUNT_ID), any())).thenReturn(List.of(WORD_ID));
    when(planner.plan(any(), anyInt(), anyInt(), any(), any()))
        .thenReturn(
            new ReminderPlanner.Schedule(
                List.of(new ReminderPlanner.ScheduledReminder(NOW.plusSeconds(60), WORD_ID)),
                java.util.Map.of(java.time.LocalDate.parse("2026-12-27"), 1)));
    when(planMapper.toEntity(any(), eq(ACCOUNT_ID), any(), any()))
        .thenAnswer(
            invocation ->
                PlanEntity.builder()
                    .ownerId(ACCOUNT_ID)
                    .clientPlanId(invocation.getArgument(2))
                    .startAt(invocation.getArgument(3))
                    .minutes(12)
                    .reminderCount(1)
                    .build());
    when(plans.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(planMapper.toResponses(any()))
        .thenAnswer(
            invocation -> {
              List<PlanEventEntity> persisted = invocation.getArgument(0);
              return persisted.stream()
                  .map(
                      event -> new ReminderEventResponse(event.getScheduledAt(), event.getWordId()))
                  .toList();
            });
  }

  private static MembershipSnapshot freeSnapshot() {
    UsageLimit limited = UsageLimit.limited(10);
    return MembershipSnapshot.free(
        new MembershipLimits(
            limited,
            limited,
            UsageLimit.limited(0),
            UsageLimit.limited(1),
            UsageLimit.limited(1),
            UsageLimit.limited(1),
            List.of(10),
            10));
  }

  private void assertValidation(PlanRequest request) {
    assertThatThrownBy(() -> service.createOrReplay(account, CLIENT_PLAN_ID, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.VALIDATION_ERROR);
    verify(usage, never()).chargeReminders(any(), any(), any());
  }
}
