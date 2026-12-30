package life.awordlater.shared.exception;

import org.springframework.http.HttpStatus;

public enum ErrorCode {
  VALIDATION_ERROR(HttpStatus.BAD_REQUEST),
  UNAUTHORIZED(HttpStatus.UNAUTHORIZED),
  WORD_NOT_FOUND(HttpStatus.NOT_FOUND),
  CONFLICT(HttpStatus.CONFLICT),
  EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT),
  EMPTY_DICTIONARY(HttpStatus.CONFLICT),
  PLAN_IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT),
  SUBSCRIPTION_CONFLICT(HttpStatus.CONFLICT),
  SUBSCRIPTION_NOT_FOUND(HttpStatus.NOT_FOUND),
  EVENT_PAYLOAD_CONFLICT(HttpStatus.CONFLICT),
  INVALID_REFUND(HttpStatus.BAD_REQUEST),
  PAYMENT_PROVIDER_UNAVAILABLE(HttpStatus.CONFLICT),
  DAILY_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS),
  OPTIMISTIC_LOCK_CONFLICT(HttpStatus.CONFLICT),
  DATA_INTEGRITY_ERROR(HttpStatus.INTERNAL_SERVER_ERROR),
  DATABASE_UNAVAILABLE(HttpStatus.INTERNAL_SERVER_ERROR),
  INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR);

  private final HttpStatus status;

  ErrorCode(HttpStatus status) {
    this.status = status;
  }

  public HttpStatus status() {
    return status;
  }
}
