# ADR-031 Assessment replay snapshots

Status: APPROVED

## Context

Assessment replay previously rebuilt the response from current progress. A later assessment could change the replayed counts of an earlier interaction.

## Decision

Successful assessments persist an immutable relational snapshot on `learning_interactions`: remembered count, not-remembered count, learned flag, learned suggestion, next review timestamp, and purpose. Identical retries return that snapshot. A different result for the same interaction returns `409`. Replay still re-checks live account, device, recycle, and language access. Premium-only `nextReviewAt` is hidden after downgrade.

Historical assessed interactions created before V31 have no snapshot. Replay of those rows returns `409 LEARNING_ASSESSMENT_CONFLICT` rather than fabricating original values.

## Consequences

Replay does not increment counters, write history, or advance schedules. Snapshot columns are relational. Serialized DTOs and JSONB are not used.
