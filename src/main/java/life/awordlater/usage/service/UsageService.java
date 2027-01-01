package life.awordlater.usage.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.MembershipEvaluation;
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
    Instant evaluatedAt = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), evaluatedAt);
    LocalDate day = usageDate(account, evaluatedAt);
    UsageCountsResponse used =
        usage
            .findCountsByOwnerIdAndUsageDate(account.id(), day)
            .orElseGet(() -> new UsageCountsResponse(0, 0));
    return usageMapper.toResponse(membership.isPremium(), day, account.zone().getId(), used);
  }

  @Transactional
  public void chargeWordAddition(AccountPrincipal account) {
    accountLocks.lockRequired(account.id());
    chargeWordAddition(account, entitlements.evaluate(account.id(), clock.instant()));
  }

  @Transactional
  public void chargeWordAddition(AccountPrincipal account, MembershipEvaluation evaluation) {
    evaluation.requireOwner(account.id());
    validateAmounts(WORD_ADDITION_CHARGE, 0);
    Instant evaluatedAt = evaluation.evaluatedAt();
    MembershipSnapshot membership = evaluation.membership();
    validateAgainstLimits(membership.limits(), WORD_ADDITION_CHARGE, 0);
    applyCharge(
        account,
        membership.limits(),
        usageDate(account, evaluatedAt),
        WORD_ADDITION_CHARGE,
        0,
        evaluatedAt);
  }

  @Transactional
  public void chargeReminders(AccountPrincipal account, Map<LocalDate, Integer> remindersByDay) {
    List<Map.Entry<LocalDate, Integer>> charges = validatedReminderCharges(remindersByDay);
    charges.sort(Map.Entry.comparingByKey());
    accountLocks.lockRequired(account.id());
    applyReminderCharges(account, entitlements.evaluate(account.id(), clock.instant()), charges);
  }

  @Transactional
  public void chargeReminders(
      AccountPrincipal account,
      MembershipEvaluation evaluation,
      Map<LocalDate, Integer> remindersByDay) {
    List<Map.Entry<LocalDate, Integer>> charges = validatedReminderCharges(remindersByDay);
    charges.sort(Map.Entry.comparingByKey());
    applyReminderCharges(account, evaluation, charges);
  }

  private void applyReminderCharges(
      AccountPrincipal account,
      MembershipEvaluation evaluation,
      List<Map.Entry<LocalDate, Integer>> charges) {
    evaluation.requireOwner(account.id());
    Instant evaluatedAt = evaluation.evaluatedAt();
    MembershipSnapshot membership = evaluation.membership();
    for (Map.Entry<LocalDate, Integer> entry : charges) {
      validateAgainstLimits(membership.limits(), 0, entry.getValue());
      applyCharge(account, membership.limits(), entry.getKey(), 0, entry.getValue(), evaluatedAt);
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
      int reminders,
      Instant evaluatedAt) {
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
            evaluatedAt);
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

  private static LocalDate usageDate(AccountPrincipal account, Instant evaluatedAt) {
    return LocalDate.ofInstant(evaluatedAt, account.zone());
  }
}
