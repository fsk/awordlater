# Learning architecture

Status: IMPLEMENTED for Phase 12 / 12.1. Daily Challenge, notifications, and offline sync remain unimplemented.

## Packages

`life.awordlater.learning` owns selection, assessment, progress, history, learned-word updates, and the internal objective recorder. Vocabulary ownership and language access stay in `word`. Membership stays in `EntitlementService`.

## Persistence

See V29. Flashcards are derived from `words` and sense tables. Learned state lives on `words.learned_at`.

## Random cycle

One cycle per account. Eligible words receive a persisted selection key. New eligible words join the current cycle. Recycled, learned, and locked words fail the eligibility join and are not selected. A word already shown in the current cycle stays consumed for that cycle if it later leaves and re-enters eligibility; it becomes selectable again in the next cycle if it is eligible then.

## Spaced repetition

Algorithm version `1`. See ADR-022.

Working assumptions:

- OD-002: interval schedule above.
- OD-003: flashcard Remembered does not count as objective correctness.
- New words join the current random cycle.
- Reactivation restores eligibility without deleting history.

## Transactions

Next-card, assessment, learned-state, and objective recording lock the account row, then write learning tables in one local transaction. Provider or AI calls are not used.

## Empty states

`POST /v1/learning/flashcards/next` returns HTTP 200 with `status=EMPTY` and a reason: `NO_VOCABULARY`, `ALL_RECYCLED`, `ALL_LEARNED`, `NO_ELIGIBLE_WORDS`, or `LANGUAGE_SELECTION_REQUIRED`. Spaced mode returns `NO_DUE` when nothing is due.

## API

- `POST /v1/learning/flashcards/next`
- `POST /v1/learning/flashcards/{interactionId}/assessment`
- `GET /v1/learning/progress`
- `GET /v1/learning/progress/{wordId}`
- `GET /v1/learning/history`
- `PUT /v1/words/{wordId}/learned`
- `GET /v1/words?learned=true|false`

Next-review timestamps are returned only for Premium membership.

## Query notes

Random pick walks the current cycle by `selection_key` and checks eligibility with a correlated `EXISTS` fenced by `OFFSET 0` so PostgreSQL uses the word primary key instead of a nested-loop join filter. Each next-card request still inserts newly eligible words into the current cycle. Measured prepared-statement count stayed 16 for 100, 1,000, and 10,000 word fixtures.
