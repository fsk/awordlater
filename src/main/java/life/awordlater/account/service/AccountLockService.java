package life.awordlater.account.service;

import java.util.UUID;
import life.awordlater.account.repository.AccountLockRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AccountLockService {

  private final AccountLockRepository accountLocks;

  public void lockRequired(UUID accountId) {
    if (!accountLocks.lockIfPresent(accountId)) {
      throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
  }
}
