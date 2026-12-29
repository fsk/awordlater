package life.awordlater.performance;

record RequestResult(WorkloadOutcome outcome, Long elapsedNanos, String errorSummary) {

  static RequestResult success(long elapsedNanos) {
    return new RequestResult(WorkloadOutcome.SUCCESS, elapsedNanos, null);
  }

  static RequestResult rejection(WorkloadOutcome outcome, long elapsedNanos, String summary) {
    if (outcome != WorkloadOutcome.EXPECTED_QUOTA_REJECTION
        && outcome != WorkloadOutcome.EXPECTED_CONFLICT) {
      throw new IllegalArgumentException("rejection outcome required");
    }
    return new RequestResult(outcome, elapsedNanos, summary);
  }

  static RequestResult timeout(Long elapsedNanos, String summary) {
    return new RequestResult(WorkloadOutcome.TIMEOUT, elapsedNanos, summary);
  }

  static RequestResult unexpected(Long elapsedNanos, String summary) {
    return new RequestResult(WorkloadOutcome.UNEXPECTED_FAILURE, elapsedNanos, summary);
  }

  boolean successful() {
    return outcome == WorkloadOutcome.SUCCESS;
  }

  boolean expectedRejection() {
    return outcome == WorkloadOutcome.EXPECTED_QUOTA_REJECTION
        || outcome == WorkloadOutcome.EXPECTED_CONFLICT;
  }

  boolean failed() {
    return outcome == WorkloadOutcome.TIMEOUT || outcome == WorkloadOutcome.UNEXPECTED_FAILURE;
  }
}
