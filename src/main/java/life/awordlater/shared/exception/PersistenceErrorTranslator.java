package life.awordlater.shared.exception;

import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class PersistenceErrorTranslator {

  public Optional<ErrorCode> businessConflict(PersistenceFailure failure) {
    if (failure == null) {
      return Optional.empty();
    }
    return switch (failure.kind()) {
      case DUPLICATE_EMAIL -> Optional.of(ErrorCode.EMAIL_ALREADY_EXISTS);
      case PLAN_IDEMPOTENCY -> Optional.of(ErrorCode.PLAN_IDEMPOTENCY_CONFLICT);
      default -> Optional.empty();
    };
  }

  public ErrorCode infrastructure(PersistenceFailure failure) {
    if (failure != null && failure.kind() == PersistenceFailure.Kind.CONNECTION) {
      return ErrorCode.DATABASE_UNAVAILABLE;
    }
    return ErrorCode.INTERNAL_SERVER_ERROR;
  }
}
