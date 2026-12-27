package life.awordlater.usage.service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.configuration.properties.UsageProperties;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.dto.response.UsageCountsResponse;
import life.awordlater.usage.dto.response.UsageResponse;
import life.awordlater.usage.mapper.UsageMapper;
import life.awordlater.usage.repository.UsageDailyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageService {

  private static final int WORD_ADDITION_CHARGE = 1;

  private final UsageDailyRepository usage;
  private final UsageMapper usageMapper;
  private final AccountLockService accountLocks;
  private final Clock clock;
  private final UsageProperties usageProperties;

  public UsageResponse currentUsage(AccountPrincipal account) {
    LocalDate day = currentUsageDate(account);
    UsageCountsResponse used =
        usage
            .findCountsByOwnerIdAndUsageDate(account.id(), day)
            .orElseGet(() -> new UsageCountsResponse(0, 0));
    return usageMapper.toResponse(account.premium(), day, account.zone().getId(), used);
  }

  @Transactional
  public void chargeWordAddition(AccountPrincipal account) {
    validateCharge(account, WORD_ADDITION_CHARGE, 0);
    accountLocks.lockRequired(account.id());
    applyCharge(account, currentUsageDate(account), WORD_ADDITION_CHARGE, 0);
  }

  @Transactional
  public void chargeReminders(AccountPrincipal account, Map<LocalDate, Integer> remindersByDay) {
    List<Map.Entry<LocalDate, Integer>> charges = validatedReminderCharges(account, remindersByDay);
    charges.sort(Map.Entry.comparingByKey());
    accountLocks.lockRequired(account.id());
    for (Map.Entry<LocalDate, Integer> entry : charges) {
      applyCharge(account, entry.getKey(), 0, entry.getValue());
    }
  }

  private List<Map.Entry<LocalDate, Integer>> validatedReminderCharges(
      AccountPrincipal account, Map<LocalDate, Integer> remindersByDay) {
    if (remindersByDay == null || remindersByDay.isEmpty()) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    List<Map.Entry<LocalDate, Integer>> charges = new ArrayList<>(remindersByDay.size());
    for (Map.Entry<LocalDate, Integer> entry : remindersByDay.entrySet()) {
      if (entry.getKey() == null || entry.getValue() == null) {
        throw new BusinessException(ErrorCode.VALIDATION_ERROR);
      }
      validateCharge(account, 0, entry.getValue());
      charges.add(Map.entry(entry.getKey(), entry.getValue()));
    }
    return charges;
  }

  private void applyCharge(AccountPrincipal account, LocalDate day, int additions, int reminders) {
    int updated =
        usage.charge(
            account.id(),
            day,
            additions,
            reminders,
            account.premium(),
            usageProperties.dailyLimit(),
            clock.instant());
    if (updated != 1) {
      throw new BusinessException(ErrorCode.DAILY_LIMIT_EXCEEDED);
    }
  }

  private void validateCharge(AccountPrincipal account, int additions, int reminders) {
    if (additions < 0 || reminders < 0 || (additions == 0 && reminders == 0)) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    if (!account.premium()
        && (additions > usageProperties.dailyLimit() || reminders > usageProperties.dailyLimit())) {
      throw new BusinessException(ErrorCode.DAILY_LIMIT_EXCEEDED);
    }
  }

  private LocalDate currentUsageDate(AccountPrincipal account) {
    return LocalDate.now(clock.withZone(account.zone()));
  }
}
