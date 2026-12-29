package life.awordlater.shared.exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {

  private final PersistenceExceptionClassifier classifier;

  @ExceptionHandler(ApplicationException.class)
  ResponseEntity<Void> handleApplication(
      ApplicationException exception, HttpServletRequest request) {
    HttpStatus status = exception.errorCode().status();
    if (status.is5xxServerError()) {
      logUnexpected(exception.errorCode(), status, exception, request);
    }
    return ResponseEntity.status(status).build();
  }

  @ExceptionHandler({
    MethodArgumentNotValidException.class,
    HandlerMethodValidationException.class,
    ConstraintViolationException.class,
    HttpMessageNotReadableException.class,
    MethodArgumentTypeMismatchException.class,
    MissingServletRequestParameterException.class
  })
  ResponseEntity<Void> handleValidation(Exception exception) {
    return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.status()).build();
  }

  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  ResponseEntity<Void> handleMethodNotSupported(HttpRequestMethodNotSupportedException exception) {
    HttpHeaders headers = new HttpHeaders();
    if (exception.getSupportedHttpMethods() != null) {
      headers.setAllow(exception.getSupportedHttpMethods());
    }
    return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).headers(headers).build();
  }

  @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
  ResponseEntity<Void> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException exception) {
    return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).build();
  }

  @ExceptionHandler(NoResourceFoundException.class)
  ResponseEntity<Void> handleMissingResource(NoResourceFoundException exception) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
  }

  @ExceptionHandler(OptimisticLockingFailureException.class)
  ResponseEntity<Void> handleOptimisticLock(
      OptimisticLockingFailureException exception, HttpServletRequest request) {
    log.info(
        "event=optimistic_lock_conflict errorCode={} httpStatus={} method={} path={} traceId={}",
        ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
        ErrorCode.OPTIMISTIC_LOCK_CONFLICT.status().value(),
        request.getMethod(),
        SafeDiagnostics.sanitizePath(request.getRequestURI()),
        MDC.get("traceId"));
    return ResponseEntity.status(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.status()).build();
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ResponseEntity<Void> handleIntegrity(
      DataIntegrityViolationException exception, HttpServletRequest request) {
    PersistenceFailure failure = classifier.classify(exception);
    if (failure.kind() == PersistenceFailure.Kind.DUPLICATE_EMAIL) {
      return ResponseEntity.status(ErrorCode.EMAIL_ALREADY_EXISTS.status()).build();
    }
    if (failure.kind() == PersistenceFailure.Kind.PLAN_IDEMPOTENCY) {
      return ResponseEntity.status(ErrorCode.PLAN_IDEMPOTENCY_CONFLICT.status()).build();
    }
    log.error(
        "event=data_integrity_failure errorCode={} httpStatus={} diagnostics={} method={} path={} traceId={}",
        ErrorCode.DATA_INTEGRITY_ERROR,
        HttpStatus.INTERNAL_SERVER_ERROR.value(),
        SafeDiagnostics.persistenceSummary(failure),
        request.getMethod(),
        SafeDiagnostics.sanitizePath(request.getRequestURI()),
        MDC.get("traceId"));
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
  }

  @ExceptionHandler(TransactionSystemException.class)
  ResponseEntity<Void> handleTransaction(
      TransactionSystemException exception, HttpServletRequest request) {
    Throwable cause = exception.getMostSpecificCause();
    PersistenceFailure failure = classifier.classify(cause == null ? exception : cause);
    if (failure.kind() == PersistenceFailure.Kind.DUPLICATE_EMAIL) {
      return ResponseEntity.status(ErrorCode.EMAIL_ALREADY_EXISTS.status()).build();
    }
    if (failure.kind() == PersistenceFailure.Kind.PLAN_IDEMPOTENCY) {
      return ResponseEntity.status(ErrorCode.PLAN_IDEMPOTENCY_CONFLICT.status()).build();
    }
    return handleDataAccessFailure(exception, failure, request);
  }

  @ExceptionHandler(DataAccessException.class)
  ResponseEntity<Void> handleDataAccess(DataAccessException exception, HttpServletRequest request) {
    return handleDataAccessFailure(exception, classifier.classify(exception), request);
  }

  private ResponseEntity<Void> handleDataAccessFailure(
      Exception exception, PersistenceFailure failure, HttpServletRequest request) {
    ErrorCode errorCode =
        failure.kind() == PersistenceFailure.Kind.CONNECTION
            ? ErrorCode.DATABASE_UNAVAILABLE
            : ErrorCode.INTERNAL_SERVER_ERROR;
    log.error(
        "event=persistence_failure errorCode={} httpStatus={} exceptionType={} diagnostics={} method={} path={} traceId={}",
        errorCode,
        errorCode.status().value(),
        SafeDiagnostics.exceptionType(exception),
        SafeDiagnostics.persistenceSummary(failure),
        request.getMethod(),
        SafeDiagnostics.sanitizePath(request.getRequestURI()),
        MDC.get("traceId"));
    return ResponseEntity.status(errorCode.status()).build();
  }

  @ExceptionHandler(ResponseStatusException.class)
  ResponseEntity<Void> handleStatus(ResponseStatusException exception) {
    return ResponseEntity.status(exception.getStatusCode()).build();
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<Void> handleUnexpected(Exception exception, HttpServletRequest request) {
    logUnexpected(
        ErrorCode.INTERNAL_SERVER_ERROR, HttpStatus.INTERNAL_SERVER_ERROR, exception, request);
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
  }

  private void logUnexpected(
      ErrorCode errorCode, HttpStatus status, Exception exception, HttpServletRequest request) {
    log.error(
        "event=unexpected_failure errorCode={} httpStatus={} exceptionType={} method={} path={} traceId={}",
        errorCode,
        status.value(),
        SafeDiagnostics.exceptionType(exception),
        request.getMethod(),
        SafeDiagnostics.sanitizePath(request.getRequestURI()),
        MDC.get("traceId"));
  }
}
