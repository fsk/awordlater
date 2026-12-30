package life.awordlater.subscription.service;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
class ProviderTransactionGuard {

  void requireNoActiveTransaction() {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException(
          "payment provider communication must run outside a database transaction");
    }
  }
}
