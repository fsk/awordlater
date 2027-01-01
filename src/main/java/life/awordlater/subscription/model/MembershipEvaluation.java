package life.awordlater.subscription.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record MembershipEvaluation(
    UUID ownerId, Instant evaluatedAt, MembershipSnapshot membership) {

  public MembershipEvaluation {
    Objects.requireNonNull(ownerId, "ownerId");
    Objects.requireNonNull(evaluatedAt, "evaluatedAt");
    Objects.requireNonNull(membership, "membership");
  }

  public void requireOwner(UUID expectedOwnerId) {
    if (!ownerId.equals(expectedOwnerId)) {
      throw new IllegalArgumentException("membership evaluation owner mismatch");
    }
  }
}
