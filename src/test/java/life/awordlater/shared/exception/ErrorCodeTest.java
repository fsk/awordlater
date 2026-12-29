package life.awordlater.shared.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ErrorCodeTest {

  @Test
  void mapsBusinessCodesToExistingHttpStatuses() {
    assertThat(ErrorCode.VALIDATION_ERROR.status()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(ErrorCode.UNAUTHORIZED.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(ErrorCode.WORD_NOT_FOUND.status()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(ErrorCode.CONFLICT.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(ErrorCode.EMAIL_ALREADY_EXISTS.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(ErrorCode.EMPTY_DICTIONARY.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(ErrorCode.PLAN_IDEMPOTENCY_CONFLICT.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(ErrorCode.DAILY_LIMIT_EXCEEDED.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    assertThat(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(ErrorCode.DATA_INTEGRITY_ERROR.status()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    assertThat(ErrorCode.DATABASE_UNAVAILABLE.status()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    assertThat(ErrorCode.INTERNAL_SERVER_ERROR.status())
        .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
  }
}
