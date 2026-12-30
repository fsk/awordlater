package life.awordlater.subscription;

import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.shared.exception.PersistenceFailure;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

public final class SubscriptionConcurrencyClassifier {

  private final PersistenceExceptionClassifier persistence;

  public SubscriptionConcurrencyClassifier(PersistenceExceptionClassifier persistence) {
    this.persistence = persistence;
  }

  public boolean duplicateProviderEvent(Throwable throwable) {
    return uniqueConflict(throwable, "uq_subscription_transactions_provider_event");
  }

  public boolean duplicateOccupyingSubscription(Throwable throwable) {
    return uniqueConflict(throwable, "uq_subscriptions_owner_occupying");
  }

  public boolean optimisticLock(Throwable throwable) {
    return hasType(throwable, ObjectOptimisticLockingFailureException.class)
        || hasType(throwable, jakarta.persistence.OptimisticLockException.class)
        || hasType(throwable, org.hibernate.StaleObjectStateException.class);
  }

  public boolean replacementConflict(Throwable throwable) {
    return optimisticLock(throwable) || duplicateOccupyingSubscription(throwable);
  }

  private boolean uniqueConflict(Throwable throwable, String constraint) {
    PersistenceFailure failure = persistence.classify(throwable);
    return "23505".equals(failure.sqlState()) && constraint.equals(failure.constraintName());
  }

  private static boolean hasType(Throwable throwable, Class<? extends Throwable> type) {
    Throwable current = throwable;
    while (current != null) {
      if (type.isInstance(current)) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }
}
