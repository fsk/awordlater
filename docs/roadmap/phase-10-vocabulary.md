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

Evolve `words`, meanings, and synonyms. Add antonyms, examples, language-pair state, recycle metadata. New Flyway files only. Phase 10.1 later removed `synonyms_specified`. No `plan_events.word_id` FK.

## Expected API impact

Phase 10.1 made `/v1/words` the only public vocabulary contract. Duplicate responses use OD-004.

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

## Status

IMPLEMENTED for `/v1/words`, recycle, cleanup, and Free/Premium pair rules. Phase 10.1 removed the unclassified legacy write path.

## Outstanding decisions

OD-001, OD-004, and OD-019 are implemented as documented working assumptions. OD-005 restore-versus-insert uses the unique classified identity and recycle-bin conflict payload.
