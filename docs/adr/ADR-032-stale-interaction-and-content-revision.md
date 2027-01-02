# ADR-032 Stale interaction and content revision

Status: APPROVED

## Context

An interaction can be delivered for one vocabulary revision and assessed after the educational content changed. A later assessment on the same word can also make an older outstanding card incompatible.

## Decision

Each interaction stores the delivered `content_revision`. Assessment verifies ownership, device authorization, language access, recycle state, and revision equality.

If educational content changed and the interaction is still unassessed, assessment returns `409 LEARNING_CONTENT_CHANGED` and writes no progress, history, or retention transition. Replay of an unassessed delivery after a content change also returns `409 LEARNING_CONTENT_CHANGED`. A later assessment on the same word makes the older unassessed interaction `409 LEARNING_INTERACTION_STALE`.

Already successful assessments keep idempotent replay, subject to current access checks. Learned-state changes do not increment `content_revision`. Metadata-only learned toggles therefore do not invalidate educational content.

## Consequences

Clients must fetch a new card after `LEARNING_CONTENT_CHANGED` or `LEARNING_INTERACTION_STALE`. Internal constraint names are not exposed.
