package life.awordlater.shared.exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ElementKind;
import jakarta.validation.Path;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  private final PersistenceExceptionClassifier classifier;
  private final PersistenceErrorTranslator translator;

  @ExceptionHandler(ApplicationException.class)
  ResponseEntity<Void> handleApplication(
      ApplicationException exception, HttpServletRequest request) {
    HttpStatus status = exception.errorCode().status();
    if (status.is5xxServerError()) {
      logUnexpected(exception.errorCode(), status, exception, request);
    }
    return ResponseEntity.status(status).build();
  }

  @ExceptionHandler(ConstraintViolationException.class)
  ResponseEntity<Void> handleConstraintViolation(
      ConstraintViolationException exception, HttpServletRequest request) {
    if (returnValueValidationFailure(exception)) {
      logUnexpected(
          ErrorCode.INTERNAL_SERVER_ERROR, HttpStatus.INTERNAL_SERVER_ERROR, exception, request);
      return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
    }
    return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.status()).build();
  }

  @ExceptionHandler(OptimisticLockingFailureException.class)
  ResponseEntity<Void> handleOptimisticLock(
      OptimisticLockingFailureException exception, HttpServletRequest request) {
    log.info(
        "event=optimistic_lock_conflict errorCode={} httpStatus={} method={} path={} traceId={}",
        ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
        ErrorCode.OPTIMISTIC_LOCK_CONFLICT.status().value(),
        request.getMethod(),
        SafeDiagnostics.diagnosticPath(request),
        MDC.get("traceId"));
    return ResponseEntity.status(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.status()).build();
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ResponseEntity<Void> handleIntegrity(
      DataIntegrityViolationException exception, HttpServletRequest request) {
    return translatePersistence(exception, request, true);
  }

  @ExceptionHandler(TransactionSystemException.class)
  ResponseEntity<Void> handleTransaction(
      TransactionSystemException exception, HttpServletRequest request) {
    return translatePersistence(exception, request, false);
  }

  @ExceptionHandler(DataAccessException.class)
  ResponseEntity<Void> handleDataAccess(DataAccessException exception, HttpServletRequest request) {
    return translatePersistence(exception, request, false);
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

  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception exception,
      Object body,
      HttpHeaders headers,
      HttpStatusCode statusCode,
      WebRequest request) {
    if (statusCode.is5xxServerError()) {
      HttpServletRequest servletRequest =
          request instanceof ServletWebRequest servlet ? servlet.getRequest() : null;
      logUnexpected(
          ErrorCode.INTERNAL_SERVER_ERROR,
          HttpStatus.valueOf(statusCode.value()),
          exception,
          servletRequest);
    }
    return new ResponseEntity<>(headers, statusCode);
  }

  private ResponseEntity<Void> translatePersistence(
      Exception exception, HttpServletRequest request, boolean integrity) {
    PersistenceFailure failure = classifier.classify(exception);
    var conflict = translator.businessConflict(failure);
    if (conflict.isPresent()) {
      return ResponseEntity.status(conflict.get().status()).build();
    }
    ErrorCode errorCode =
        integrity ? ErrorCode.DATA_INTEGRITY_ERROR : translator.infrastructure(failure);
    log.error(
        "event={} errorCode={} httpStatus={} exceptionType={} diagnostics={} method={} path={} traceId={}",
        integrity ? "data_integrity_failure" : "persistence_failure",
        errorCode,
        errorCode.status().value(),
        SafeDiagnostics.exceptionType(exception),
        SafeDiagnostics.persistenceSummary(failure),
        request.getMethod(),
        SafeDiagnostics.diagnosticPath(request),
        MDC.get("traceId"));
    return ResponseEntity.status(errorCode.status()).build();
  }

  private static boolean returnValueValidationFailure(ConstraintViolationException exception) {
    for (ConstraintViolation<?> violation : exception.getConstraintViolations()) {
      for (Path.Node node : violation.getPropertyPath()) {
        if (node.getKind() == ElementKind.RETURN_VALUE) {
          return true;
        }
      }
    }
    return false;
  }

  private void logUnexpected(
      ErrorCode errorCode, HttpStatus status, Exception exception, HttpServletRequest request) {
    log.error(
        "event=unexpected_failure errorCode={} httpStatus={} exceptionType={} method={} path={} traceId={}",
        errorCode,
        status.value(),
        SafeDiagnostics.exceptionType(exception),
        request == null ? "unknown" : request.getMethod(),
        request == null ? "/" : SafeDiagnostics.diagnosticPath(request),
        MDC.get("traceId"));
  }
}
