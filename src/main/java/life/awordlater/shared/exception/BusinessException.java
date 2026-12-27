package life.awordlater.shared.exception;

public class BusinessException extends ApplicationException {

  public BusinessException(ErrorCode errorCode) {
    super(errorCode);
  }

  public BusinessException(ErrorCode errorCode, Throwable cause) {
    super(errorCode, cause);
  }
}
