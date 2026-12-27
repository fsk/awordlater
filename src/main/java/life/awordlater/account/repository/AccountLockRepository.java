package life.awordlater.account.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.UUID;
import life.awordlater.account.entity.AccountEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AccountLockRepository {

  private final AccountRepository accounts;
  private final EntityManager entityManager;

  public boolean lockIfPresent(UUID accountId) {
    if (writeLockAlreadyHeld(accountId)) {
      return true;
    }
    return accounts.findByIdForUpdate(accountId).isPresent();
  }

  // Hibernate's getReference() returns a proxy and associates it with the current
  // persistence context, so contains() is typically true even when the row was never
  // loaded. The guard remains because getLockMode() is only defined for a managed
  // instance. A managed write lock means this transaction already serialized the row.
  // AccountLockLifecycleIT records the actual provider behavior and SQL count.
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
