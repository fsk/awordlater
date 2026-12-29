package life.awordlater.usage.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.configuration.properties.UsageProperties;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.dto.response.UsageCountsResponse;
import life.awordlater.usage.dto.response.UsageResponse;
import life.awordlater.usage.mapper.UsageMapper;
import life.awordlater.usage.repository.UsageDailyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class UsageServiceTest {

  private static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final int DAILY_LIMIT = 10;

  @Mock UsageDailyRepository usage;
  @Mock UsageMapper usageMapper;
  @Mock AccountLockService accountLocks;

  private UsageService service;
  private AccountPrincipal freeUtc;

  @BeforeEach
  void setUp() {
    service =
        new UsageService(
            usage,
            usageMapper,
            accountLocks,
            Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneId.of("UTC")),
            new UsageProperties(DAILY_LIMIT));
    freeUtc = new AccountPrincipal(ACCOUNT_ID, ZoneId.of("UTC"), false);
  }

  @Test
  void currentUsageWithoutRecordReturnsZeroCounts() {
    when(usage.findCountsByOwnerIdAndUsageDate(ACCOUNT_ID, LocalDate.parse("2026-12-27")))
        .thenReturn(Optional.empty());
    when(usageMapper.toResponse(
            false, LocalDate.parse("2026-12-27"), "UTC", new UsageCountsResponse(0, 0)))
        .thenReturn(
            new UsageResponse(
                false, LocalDate.parse("2026-12-27"), "UTC", new UsageCountsResponse(0, 0)));

    UsageResponse response = service.currentUsage(freeUtc);

    assertThat(response.used().additions()).isZero();
    assertThat(response.used().reminders()).isZero();
    assertThat(response.day()).isEqualTo(LocalDate.parse("2026-12-27"));
  }

  @Test
  void currentUsageWithExistingRecordMapsCounts() {
    UsageCountsResponse counts = new UsageCountsResponse(4, 6);
    when(usage.findCountsByOwnerIdAndUsageDate(ACCOUNT_ID, LocalDate.parse("2026-12-27")))
        .thenReturn(Optional.of(counts));
    when(usageMapper.toResponse(false, LocalDate.parse("2026-12-27"), "UTC", counts))
        .thenReturn(new UsageResponse(false, LocalDate.parse("2026-12-27"), "UTC", counts));

    UsageResponse response = service.currentUsage(freeUtc);

    assertThat(response.used()).isEqualTo(counts);
  }

  @Test
  void successfulWordAdditionChargesCurrentLocalDate() {
    stubSuccessfulCharge();

    service.chargeWordAddition(freeUtc);

    verify(usage)
        .charge(
            eq(ACCOUNT_ID),
            eq(LocalDate.parse("2026-12-27")),
            eq(1),
            eq(0),
            eq(false),
            eq(DAILY_LIMIT),
            eq(Instant.parse("2026-12-27T12:00:00Z")));
    verify(accountLocks).lockRequired(ACCOUNT_ID);
  }

  @Test
  void wordAdditionAtDailyLimitBoundaryIsAccepted() {
    service =
        new UsageService(
            usage,
            usageMapper,
            accountLocks,
            Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneId.of("UTC")),
            new UsageProperties(1));
    stubSuccessfulCharge();

    service.chargeWordAddition(freeUtc);

    verify(usage)
        .charge(
            eq(ACCOUNT_ID),
            eq(LocalDate.parse("2026-12-27")),
            eq(1),
            eq(0),
            eq(false),
            eq(1),
            any());
  }

  @Test
  void successfulReminderChargeUsesProvidedDay() {
    stubSuccessfulCharge();

    service.chargeReminders(freeUtc, Map.of(LocalDate.parse("2026-12-28"), 3));

    verify(usage)
        .charge(
            eq(ACCOUNT_ID),
            eq(LocalDate.parse("2026-12-28")),
            eq(0),
            eq(3),
            eq(false),
            eq(DAILY_LIMIT),
            any());
  }

  @Test
  void exactDailyLimitIsAccepted() {
    stubSuccessfulCharge();

    service.chargeReminders(freeUtc, Map.of(LocalDate.parse("2026-12-27"), DAILY_LIMIT));

    verify(usage).charge(any(), any(), eq(0), eq(DAILY_LIMIT), eq(false), eq(DAILY_LIMIT), any());
  }

  @Test
  void reminderChargeAboveLimitIsRejected() {
    assertThatThrownBy(
            () -> service.chargeReminders(freeUtc, Map.of(LocalDate.parse("2026-12-27"), 11)))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);
    verifyNoPersistence();
  }

  @Test
  void invalidInternalChargeAmountsAreRejected() {
    assertValidationRejected(Map.of(LocalDate.parse("2026-12-27"), -1));
    assertValidationRejected(Map.of(LocalDate.parse("2026-12-27"), 0));
    assertValidationRejected(null);
    assertValidationRejected(Map.of());
  }

  @Test
  void nullDateKeysAndNullReminderCountsAreRejected() {
    Map<LocalDate, Integer> nullKey = new HashMap<>();
    nullKey.put(null, 1);
    assertValidationRejected(nullKey);

    Map<LocalDate, Integer> nullCount = new HashMap<>();
    nullCount.put(LocalDate.parse("2026-12-27"), null);
    assertValidationRejected(nullCount);
  }

  @Test
  void laterInvalidEntryIsRejectedBeforeAnyLockOrCharge() {
    Map<LocalDate, Integer> reminders = new LinkedHashMap<>();
    reminders.put(LocalDate.parse("2026-12-27"), 1);
    reminders.put(LocalDate.parse("2026-12-28"), -1);

    assertValidationRejected(reminders);
  }

  @Test
  void validatedChargesAreSnapshottedBeforeLocking() {
    stubSuccessfulCharge();
    Map<LocalDate, Integer> reminders = new HashMap<>();
    LocalDate day = LocalDate.parse("2026-12-27");
    reminders.put(day, 2);
    doAnswer(
            invocation -> {
              reminders.put(day, 9);
              return null;
            })
        .when(accountLocks)
        .lockRequired(ACCOUNT_ID);

    service.chargeReminders(freeUtc, reminders);

    verify(usage).charge(eq(ACCOUNT_ID), eq(day), eq(0), eq(2), eq(false), eq(DAILY_LIMIT), any());
  }

  @Test
  void premiumAccountMayExceedFreeLimit() {
    AccountPrincipal premium = new AccountPrincipal(ACCOUNT_ID, ZoneId.of("UTC"), true);
    when(usage.charge(any(), any(), anyInt(), anyInt(), eq(true), eq(DAILY_LIMIT), any()))
        .thenReturn(1);

    service.chargeReminders(premium, Map.of(LocalDate.parse("2026-12-27"), 25));

    verify(usage).charge(any(), any(), eq(0), eq(25), eq(true), eq(DAILY_LIMIT), any());
    verify(accountLocks).lockRequired(ACCOUNT_ID);
  }

  @Test
  void multipleUsageDatesAreChargedInChronologicalOrder() {
    stubSuccessfulCharge();
    Map<LocalDate, Integer> reminders = new LinkedHashMap<>();
    reminders.put(LocalDate.parse("2026-12-29"), 1);
    reminders.put(LocalDate.parse("2026-12-27"), 2);
    reminders.put(LocalDate.parse("2026-12-28"), 3);

    service.chargeReminders(freeUtc, reminders);

    ArgumentCaptor<LocalDate> days = ArgumentCaptor.forClass(LocalDate.class);
    verify(usage, times(3))
        .charge(eq(ACCOUNT_ID), days.capture(), eq(0), anyInt(), eq(false), eq(DAILY_LIMIT), any());
    verify(accountLocks, times(1)).lockRequired(ACCOUNT_ID);
    assertThat(days.getAllValues())
        .containsExactly(
            LocalDate.parse("2026-12-27"),
            LocalDate.parse("2026-12-28"),
            LocalDate.parse("2026-12-29"));
  }

  @Test
  void repositoryZeroAffectedRowsBecomesDailyLimitExceeded() {
    when(usage.charge(any(), any(), anyInt(), anyInt(), anyBoolean(), anyInt(), any()))
        .thenReturn(0);

    assertThatThrownBy(() -> service.chargeWordAddition(freeUtc))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);
  }

  @Test
  void istanbulMidnightUsesNextLocalDate() {
    service =
        new UsageService(
            usage,
            usageMapper,
            accountLocks,
            Clock.fixed(Instant.parse("2026-12-27T21:30:00Z"), ZoneId.of("UTC")),
            new UsageProperties(DAILY_LIMIT));
    AccountPrincipal istanbul =
        new AccountPrincipal(ACCOUNT_ID, ZoneId.of("Europe/Istanbul"), false);
    stubSuccessfulCharge();

    service.chargeWordAddition(istanbul);

    verify(usage)
        .charge(
            eq(ACCOUNT_ID),
            eq(LocalDate.parse("2026-12-28")),
            eq(1),
            eq(0),
            eq(false),
            eq(DAILY_LIMIT),
            any());
  }

  @Test
  void utcDateBoundaryStaysOnUtcCalendarDay() {
    service =
        new UsageService(
            usage,
            usageMapper,
            accountLocks,
            Clock.fixed(Instant.parse("2026-12-27T23:30:00Z"), ZoneId.of("UTC")),
            new UsageProperties(DAILY_LIMIT));
    stubSuccessfulCharge();

    service.chargeWordAddition(freeUtc);

    verify(usage)
        .charge(
            eq(ACCOUNT_ID),
            eq(LocalDate.parse("2026-12-27")),
            eq(1),
            eq(0),
            eq(false),
            eq(DAILY_LIMIT),
            any());
  }

  @Test
  void daylightSavingTransitionUsesZoneLocalDate() {
    service =
        new UsageService(
            usage,
            usageMapper,
            accountLocks,
            Clock.fixed(Instant.parse("2026-03-08T06:30:00Z"), ZoneId.of("UTC")),
            new UsageProperties(DAILY_LIMIT));
    AccountPrincipal newYork =
        new AccountPrincipal(ACCOUNT_ID, ZoneId.of("America/New_York"), false);
    stubSuccessfulCharge();

    service.chargeWordAddition(newYork);

    verify(usage)
        .charge(
            eq(ACCOUNT_ID),
            eq(LocalDate.parse("2026-03-08")),
            eq(1),
            eq(0),
            eq(false),
            eq(DAILY_LIMIT),
            any());
  }

  private void stubSuccessfulCharge() {
    when(usage.charge(any(), any(), anyInt(), anyInt(), anyBoolean(), anyInt(), any()))
        .thenReturn(1);
  }

  private void assertValidationRejected(Map<LocalDate, Integer> reminders) {
    assertThatThrownBy(() -> service.chargeReminders(freeUtc, reminders))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.VALIDATION_ERROR);
    verifyNoPersistence();
  }

  private void verifyNoPersistence() {
    verify(usage, never()).charge(any(), any(), anyInt(), anyInt(), anyBoolean(), anyInt(), any());
    verify(accountLocks, never()).lockRequired(any());
  }
}
