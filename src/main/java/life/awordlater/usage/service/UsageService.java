package life.awordlater.usage.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import life.awordlater.account.entity.AccountEntity;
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
  private final EntityManager entityManager;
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
    lockAccount(account);
    applyCharge(account, currentUsageDate(account), WORD_ADDITION_CHARGE, 0);
  }

  @Transactional
  public void chargeReminders(AccountPrincipal account, Map<LocalDate, Integer> remindersByDay) {
    if (remindersByDay == null) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    List<Map.Entry<LocalDate, Integer>> charges = new ArrayList<>(remindersByDay.entrySet());
    charges.sort(Map.Entry.comparingByKey());
    for (Map.Entry<LocalDate, Integer> entry : charges) {
      validateCharge(account, 0, entry.getValue());
    }
    lockAccount(account);
    for (Map.Entry<LocalDate, Integer> entry : charges) {
      applyCharge(account, entry.getKey(), 0, entry.getValue());
    }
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

  private void lockAccount(AccountPrincipal account) {
    if (accountWriteLockHeld(account.id())) {
      return;
    }
    accounts
        .findByIdForUpdate(account.id())
        .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
  }

  // Plan creation already locks the account row for idempotency. Reusing that
  // persistence-context lock avoids a second FOR UPDATE in the same transaction.
  private boolean accountWriteLockHeld(UUID accountId) {
    AccountEntity reference = entityManager.getReference(AccountEntity.class, accountId);
    if (!entityManager.contains(reference)) {
      return false;
    }
    LockModeType lockMode = entityManager.getLockMode(reference);
    return lockMode == LockModeType.PESSIMISTIC_WRITE
        || lockMode == LockModeType.PESSIMISTIC_FORCE_INCREMENT;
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
