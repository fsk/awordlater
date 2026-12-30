package life.awordlater.subscription.service;

import java.util.UUID;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.shared.exception.PersistenceFailure;
import life.awordlater.subscription.model.EventProcessingResult;
import life.awordlater.subscription.model.VerifiedPaymentEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SubscriptionEventProcessor {

  private final SubscriptionEventApplicator applicator;
  private final PersistenceExceptionClassifier classifier;

  public EventProcessingResult apply(UUID ownerId, VerifiedPaymentEvent event) {
    try {
      return applicator.apply(ownerId, event);
    } catch (DataIntegrityViolationException exception) {
      PersistenceFailure failure = classifier.classify(exception);
      if ("23505".equals(failure.sqlState())
          && ("uq_subscription_transactions_provider_event".equals(failure.constraintName())
              || "uq_subscription_transactions_applied_charge".equals(failure.constraintName())
              || "uq_subscription_transactions_applied_refund".equals(failure.constraintName()))) {
        return applicator.resolveDuplicate(ownerId, event);
      }
      throw exception;
    }
  }
}
