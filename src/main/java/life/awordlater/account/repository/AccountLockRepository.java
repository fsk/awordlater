package life.awordlater.account.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.UUID;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AccountLockRepository {

  private final AccountRepository accounts;
  private final EntityManager entityManager;

  public void lockIfNecessary(UUID accountId) {
    if (writeLockAlreadyHeld(accountId)) {
      return;
    }
    accounts
        .findByIdForUpdate(accountId)
        .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
  }

  // getReference() returns a proxy without a SELECT. contains() is then required
  // before getLockMode(): an unmanaged proxy is not in the persistence context, and
  // inspecting its lock mode would fail. A managed write lock means this transaction
  // already serialized the account row.
  private boolean writeLockAlreadyHeld(UUID accountId) {
    AccountEntity reference = entityManager.getReference(AccountEntity.class, accountId);
    if (!entityManager.contains(reference)) {
      return false;
    }
    LockModeType lockMode = entityManager.getLockMode(reference);
    return lockMode == LockModeType.PESSIMISTIC_WRITE
        || lockMode == LockModeType.PESSIMISTIC_FORCE_INCREMENT;
  }
}
