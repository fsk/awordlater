# Phase 10 — Multilingual vocabulary

## Objective

Evolve the personal word collection into a multilingual, sense-aware vocabulary with duplicate prevention and a 30-day recycle bin.

## Scope

- Source and target language modeling
- Multiple meanings
- Multilingual synonyms and antonyms
- Example sentences
- Language-pair restrictions
- Duplicate prevention
- Recycle bin

## Out of scope

AI generation, flashcard algorithm, challenge, notifications, paid dictionary providers.

## Dependencies

Phase 8 for Free versus Premium language-pair limits. Current word API compatibility plan.

## Expected database impact

Evolve `words`, meanings, and synonyms. Add antonyms, examples, language-pair state, recycle metadata. New Flyway files only. Keep `synonyms_specified` while the current API remains. No `plan_events.word_id` FK.

## Expected API impact

Current `{word, meanings, synonyms, language}` must remain until a versioned or approved contract change. Duplicate responses need OD-004.

## Business invariants

VOC-001–VOC-018. Free pair is fixed. Downgrade locks other pairs without deleting data. Restore does not consume addition quota. Database uniqueness is final.

## Unit tests

Normalization cases including Turkish I, required fields, recycle state transitions.

## Integration tests

Create, edit, duplicate, recycle, restore, downgrade lock, Premium unlock.

## Concurrency tests

Concurrent duplicate inserts; restore versus insert; restore versus purge.

## Security considerations

Ownership remains 404 for other accounts. Recycle bin must not leak another user's entries.

## Acceptance criteria

- Arbitrary BCP 47 pairs work.
- Free users cannot add a second pair.
- Duplicates do not consume quota.
- Recycle preserves content and history for 30 days.

## Outstanding decisions

OD-001, OD-004, OD-005, OD-019. Compatibility window for the current `language` field.
