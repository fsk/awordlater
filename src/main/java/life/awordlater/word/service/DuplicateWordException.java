package life.awordlater.word.service;

import life.awordlater.shared.exception.ApplicationException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.word.dto.response.DuplicateWordResponse;

public class DuplicateWordException extends ApplicationException {

  private final DuplicateWordResponse response;

  public DuplicateWordException(DuplicateWordResponse response) {
    super(response.deleted() ? ErrorCode.WORD_IN_RECYCLE_BIN : ErrorCode.WORD_ALREADY_EXISTS);
    this.response = response;
  }

  public DuplicateWordResponse response() {
    return response;
  }
}
