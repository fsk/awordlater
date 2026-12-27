package life.awordlater.usage.service;

import java.time.Clock;
import java.time.LocalDate;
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

  private final UsageDailyRepository usage;
  private final UsageMapper usageMapper;
  private final Clock clock;
  private final UsageProperties usageProperties;

  public UsageResponse currentUsage(AccountPrincipal account) {
    LocalDate day = LocalDate.now(clock.withZone(account.zone()));
    UsageCountsResponse used =
        usage
            .findByOwnerIdAndUsageDate(account.id(), day)
            .map(usageMapper::toCounts)
            .orElseGet(() -> new UsageCountsResponse(0, 0));
    return usageMapper.toResponse(account.premium(), day, account.zone().getId(), used);
  }

  @Transactional
  public void charge(AccountPrincipal account, LocalDate day, int additions, int reminders) {
    if (!account.premium() && reminders > usageProperties.dailyLimit()) {
      throw new BusinessException(ErrorCode.DAILY_LIMIT_EXCEEDED);
    }
    int updated =
        usage.charge(
            account.id(),
            day,
            additions,
            reminders,
            account.premium(),
            usageProperties.dailyLimit(),
            clock.instant());
    if (updated == 0) {
      throw new BusinessException(ErrorCode.DAILY_LIMIT_EXCEEDED);
    }
  }
}
