# ADR-036 Learning lifecycle revision and stale interactions

Status: APPROVED

## Context

Educational `content_revision` does not change when a word is marked learned, reactivated, or moved through retention. An outstanding card could still be assessed after another device changed the learning lifecycle. Timestamp ordering is not sufficient because two events can share a timestamp.

## Decision

Each word stores a monotonic `learning_revision`. Delivery copies that revision onto the interaction. An unassessed interaction is stale when the delivered learning revision differs from the current word revision. The assessment then returns `409 LEARNING_INTERACTION_STALE` and writes no counters, retention change, schedule change, or history.

Content revision remains a separate check and still returns `409 LEARNING_CONTENT_CHANGED`. Completed identical assessments keep idempotent replay, subject to live access checks.

Legacy outstanding interactions whose original delivery cannot be verified are marked `delivery_verified = false` and cannot change current learning state.

## Consequences

Learned, unlearned, retention, recycle, and restore transitions invalidate outstanding incompatible cards even when the lifecycle later returns to a similar visible state. Clients must fetch a new card after a stale rejection.
