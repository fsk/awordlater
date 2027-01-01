# ADR-023 Learning interaction idempotency

Status: APPROVED

## Context

HTTP retries must not consume extra random-cycle slots or apply an assessment twice.

## Decision

`POST /v1/learning/flashcards/next` requires a client `requestId`. `(owner_id, request_id)` is unique. The same request and mode replay the original interaction. The same request with a different mode returns `409 LEARNING_REQUEST_CONFLICT`.

Assessment of an interaction is applied once. The same result replays the stored progress. A different result returns `409 LEARNING_ASSESSMENT_CONFLICT`.

Replay still checks current ownership, device authorization, recycle state, and language access. Idempotency is enforced in PostgreSQL, not in memory.

An abandoned unassessed card keeps its cycle slot. The next request with a new `requestId` continues. Assessment is not required to navigate.

## Consequences

Lost responses remain recoverable. Automatic retries cannot skip the non-repeating rule.
