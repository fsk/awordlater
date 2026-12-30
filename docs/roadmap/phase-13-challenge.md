# Phase 13 — Daily Challenge

## Objective

Add Daily Challenge eligibility, multiple-choice generation, and idempotent correct-answer tracking.

## Scope

- Eligibility
- Multiple-choice generation
- Correct answer tracking
- Daily progress
- Idempotent answer acceptance

## Out of scope

Native app blocking (Phase 16), push scheduling (Phase 14), AI distractors.

## Dependencies

Phase 12 learning and question rules. Phase 10 eligible vocabulary. Phase 8 challenge target configurability.

## Expected database impact

Challenge day records and answer records. New Flyway files. Progress is distinct from notification quota.

## Expected API impact

Challenge status, question fetch, answer submit. Online responses must not include the correct answer before submission.

## Business invariants

CHL-001–CHL-011, LRN-011–LRN-013. Free target 10. Premium configurable. Local-day reset. Logical question counts once. In-app questions can complete the challenge even if notification quota is exhausted. CHL-012 / PR-003 remain PROPOSED until product confirmation.

## Unit tests

Eligibility at 19/20 words, target configuration, scoring, skip ambiguous candidates.

## Integration tests

Complete challenge, multi-device duplicate submit, downgrade target, insufficient distractors.

## Concurrency tests

Two devices submitting the same logical question; progress increment races.

## Security considerations

Backend evaluates answers. Do not leak correct answers in ordinary online question payloads.

## Acceptance criteria

- Challenge stays locked below 20 eligible words.
- Restrictions are not enabled before eligibility.
- Duplicate submissions do not double-count.
- Inability to generate questions does not permanently block app access.

## Outstanding decisions

OD-007, OD-008, OD-020.
