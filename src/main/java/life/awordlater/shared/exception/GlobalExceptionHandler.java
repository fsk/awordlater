package life.awordlater.shared.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

  @ExceptionHandler(ApplicationException.class)
  ResponseEntity<Void> handleApplication(ApplicationException exception) {
    return ResponseEntity.status(exception.errorCode().status()).build();
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<Void> handleValidation(MethodArgumentNotValidException exception) {
    return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.status()).build();
  }

  @ExceptionHandler(OptimisticLockingFailureException.class)
  ResponseEntity<Void> handleOptimisticLock(OptimisticLockingFailureException exception) {
    log.warn("event=optimistic_lock_conflict errorCode={}", ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    return ResponseEntity.status(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.status()).build();
  }

  @ExceptionHandler(ResponseStatusException.class)
  ResponseEntity<Void> handleStatus(ResponseStatusException exception) {
    return ResponseEntity.status(exception.getStatusCode()).build();
  }
}
