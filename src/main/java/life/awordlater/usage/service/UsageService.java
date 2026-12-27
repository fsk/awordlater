package life.awordlater.usage.service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;
import life.awordlater.account.repository.AccountRepository;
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
  private final AccountRepository accounts;
  private final Clock clock;
  private final UsageProperties usageProperties;

  public UsageResponse currentUsage(AccountPrincipal account) {
    LocalDate day = currentUsageDate(account);
    UsageCountsResponse used =
        usage
            .findByOwnerIdAndUsageDate(account.id(), day)
            .map(usageMapper::toCounts)
            .orElseGet(() -> new UsageCountsResponse(0, 0));
    return usageMapper.toResponse(account.premium(), day, account.zone().getId(), used);
  }

  @Transactional
  public void chargeWordAddition(AccountPrincipal account) {
    charge(account, currentUsageDate(account), WORD_ADDITION_CHARGE, 0);
  }

  @Transactional
  public void chargeReminders(AccountPrincipal account, Map<LocalDate, Integer> remindersByDay) {
    if (remindersByDay == null) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    remindersByDay.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(entry -> charge(account, entry.getKey(), 0, entry.getValue()));
  }

  private void charge(AccountPrincipal account, LocalDate day, int additions, int reminders) {
    validateCharge(account, additions, reminders);
    accounts
        .findByIdForUpdate(account.id())
        .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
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
