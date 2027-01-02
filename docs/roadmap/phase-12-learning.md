# Phase 12 — Flashcards and learning

Phase 12.2 through 12.9 are implemented in the current backend: skipped-card study rounds, adaptive Premium selection, retention checks, assessment snapshots, ownership integrity, currently selectable round exhaustion, memory-check reactivation, learning-state revision, and delivery replay snapshots. Phase 13 Daily Challenge remains unimplemented.

## Objective

Make flashcard practice a backend-supported learning loop with history, selection, and learned-word management.

## Scope

- Flashcard practice
- Learning history
- Non-repeating random selection
- Spaced repetition
- Learned word management

## Out of scope

Daily Challenge scoring, push delivery, offline packages. Pronunciation remains native TTS.

## Dependencies

Phase 10 vocabulary, recycle, learned exclusions, language-pair locks.

## Expected database impact

Learning history and progress structures. Learned flag on vocabulary. New Flyway files.

## Expected API impact

Practice, answer/self-assessment, learned mark, learned filter. Current `GET /v1/words` remains until clients migrate.

## Business invariants

LRN-001–LRN-010. Self-assessment writes history and does not increment challenge counters. Suggestion after five distinct local correct days does not auto-mark learned. Backend owns the algorithm.

## Unit tests

Cycle exhaustion, learned exclusion, suggestion trigger, Free versus Premium selection mode.

## Integration tests

Practice session, history persistence, restore learned word to pool.

## Concurrency tests

Concurrent self-assessments on the same word; selection versus delete.

## Security considerations

History is owner-scoped. Do not expose other users' learning data.

## Acceptance criteria

- Free and Premium can practice without a daily flashcard cap.
- Free selection does not repeat until the eligible pool is exhausted.
- Learned words leave active study and can return.

## Outstanding decisions

Working implementations are recorded for OD-002, OD-003, and current-cycle insertion. They remain working assumptions, not scientifically validated learning claims.
