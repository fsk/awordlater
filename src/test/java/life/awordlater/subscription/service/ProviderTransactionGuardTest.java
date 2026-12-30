package life.awordlater.subscription.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class ProviderTransactionGuardTest {

  private final ProviderTransactionGuard guard = new ProviderTransactionGuard();

  @AfterEach
  void clearTransactionState() {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.clear();
    }
    TransactionSynchronizationManager.setActualTransactionActive(false);
  }

  @Test
  void allowsProviderCommunicationWhenNoTransactionIsActive() {
    assertThatCode(guard::requireNoActiveTransaction).doesNotThrowAnyException();
  }

  @Test
  void rejectsProviderCommunicationInsideAnActiveTransaction() {
    TransactionSynchronizationManager.setActualTransactionActive(true);
    assertThatThrownBy(guard::requireNoActiveTransaction).isInstanceOf(IllegalStateException.class);
  }
}
