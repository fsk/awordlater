# ADR-033 Learning ownership integrity

Status: APPROVED

## Context

Separate foreign keys on `owner_id` and `word_id` could allow a learning row to reference a word owned by another account.

## Decision

`words` has unique `(owner_id, id)`. Learning progress, interactions, history, study-round words, objective days, objective sources, and retention rows use composite foreign keys to that pair. History references interactions through `(owner_id, interaction_id)` with `ON DELETE SET NULL (interaction_id)` so `owner_id` stays non-null.

Invalid cross-account inserts fail with SQLSTATE `23503`. Valid rows are left unchanged. Cascades follow word or account deletion.

## Consequences

Upgrade migrations add the composite constraints without deleting existing valid data. Direct SQL tests assert the constraint failures.
