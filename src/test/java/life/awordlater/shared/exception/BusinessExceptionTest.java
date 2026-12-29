package life.awordlater.shared.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BusinessExceptionTest {

  @Test
  void preservesErrorCodeAndCause() {
    IllegalStateException cause = new IllegalStateException("root");
    BusinessException exception = new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS, cause);

    assertThat(exception.errorCode()).isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS);
    assertThat(exception.getCause()).isSameAs(cause);
    assertThat(exception.getMessage()).isEqualTo("EMAIL_ALREADY_EXISTS");
  }
}
