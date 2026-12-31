package life.awordlater.usage.service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.MembershipLimits;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.model.UsageLimit;
import life.awordlater.subscription.service.EntitlementService;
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
  private final EntitlementService entitlements;
  private final Clock clock;

  public UsageResponse currentUsage(AccountPrincipal account) {
    MembershipSnapshot membership = entitlements.resolve(account.id());
    LocalDate day = currentUsageDate(account);
    UsageCountsResponse used =
        usage
            .findCountsByOwnerIdAndUsageDate(account.id(), day)
            .orElseGet(() -> new UsageCountsResponse(0, 0));
    return usageMapper.toResponse(membership.isPremium(), day, account.zone().getId(), used);
  }

  @Transactional
  public void chargeWordAddition(AccountPrincipal account) {
    validateAmounts(WORD_ADDITION_CHARGE, 0);
    accountLocks.lockRequired(account.id());
    MembershipSnapshot membership = entitlements.resolve(account.id());
    validateAgainstLimits(membership.limits(), WORD_ADDITION_CHARGE, 0);
    applyCharge(account, membership.limits(), currentUsageDate(account), WORD_ADDITION_CHARGE, 0);
  }

  @Transactional
  public void chargeReminders(AccountPrincipal account, Map<LocalDate, Integer> remindersByDay) {
    List<Map.Entry<LocalDate, Integer>> charges = validatedReminderCharges(remindersByDay);
    charges.sort(Map.Entry.comparingByKey());
    accountLocks.lockRequired(account.id());
    MembershipSnapshot membership = entitlements.resolve(account.id());
    for (Map.Entry<LocalDate, Integer> entry : charges) {
      validateAgainstLimits(membership.limits(), 0, entry.getValue());
      applyCharge(account, membership.limits(), entry.getKey(), 0, entry.getValue());
    }
  }

  private List<Map.Entry<LocalDate, Integer>> validatedReminderCharges(
      Map<LocalDate, Integer> remindersByDay) {
    if (remindersByDay == null || remindersByDay.isEmpty()) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    List<Map.Entry<LocalDate, Integer>> charges = new ArrayList<>(remindersByDay.size());
    for (Map.Entry<LocalDate, Integer> entry : remindersByDay.entrySet()) {
      if (entry.getKey() == null || entry.getValue() == null) {
        throw new BusinessException(ErrorCode.VALIDATION_ERROR);
      }
      validateAmounts(0, entry.getValue());
      charges.add(Map.entry(entry.getKey(), entry.getValue()));
    }
    return charges;
  }

  private void applyCharge(
      AccountPrincipal account,
      MembershipLimits limits,
      LocalDate day,
      int additions,
      int reminders) {
    UsageLimit additionLimit = limits.dailyWordAdditions();
    UsageLimit reminderLimit = limits.dailyScheduledQuestions();
    int updated =
        usage.charge(
            account.id(),
            day,
            additions,
            reminders,
            additionLimit.isUnlimited(),
            finiteOrZero(additionLimit),
            reminderLimit.isUnlimited(),
            finiteOrZero(reminderLimit),
            clock.instant());
    if (updated != 1) {
      throw new BusinessException(ErrorCode.DAILY_LIMIT_EXCEEDED);
    }
  }

  private void validateAmounts(int additions, int reminders) {
    if (additions < 0 || reminders < 0 || (additions == 0 && reminders == 0)) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
  }

  private void validateAgainstLimits(MembershipLimits limits, int additions, int reminders) {
    if (additions > 0 && !limits.dailyWordAdditions().allows(0, additions)) {
      throw new BusinessException(ErrorCode.DAILY_LIMIT_EXCEEDED);
    }
    if (reminders > 0 && !limits.dailyScheduledQuestions().allows(0, reminders)) {
      throw new BusinessException(ErrorCode.DAILY_LIMIT_EXCEEDED);
    }
  }

  private static int finiteOrZero(UsageLimit limit) {
    if (limit.isUnlimited()) {
      return 0;
    }
    long value = limit.finiteValue();
    if (value > Integer.MAX_VALUE) {
      throw new IllegalStateException("membership usage limit exceeds integer range");
    }
    return (int) value;
  }

  private LocalDate currentUsageDate(AccountPrincipal account) {
    return LocalDate.now(clock.withZone(account.zone()));
  }
}
