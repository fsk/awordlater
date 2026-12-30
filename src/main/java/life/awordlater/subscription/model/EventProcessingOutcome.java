package life.awordlater.subscription.model;

public enum EventProcessingOutcome {
  APPLIED,
  REPLAYED,
  CONFLICT,
  IGNORED,
  UNRESOLVED,
  RECONCILIATION_REQUIRED
}
