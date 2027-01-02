# Learning architecture

Status: IMPLEMENTED for Phase 12 through 12.9. Daily Challenge, notifications, and offline sync remain unimplemented.

## Packages

`life.awordlater.learning` owns selection, assessment, progress, history, learned-word updates, retention, reactivation, and the internal objective recorder. `FlashcardService` locks the account, resolves membership, replays requests, and delegates selection. `RandomSelectionService`, `SpacedSelectionService`, and `StudyRoundService` own candidate selection and durable rounds. Vocabulary ownership and language access stay in `word`. Membership stays in `EntitlementService`. Pure policies live in `learning.policy` and do not depend on Spring or repositories.

## Persistence

See V29 through V40. Flashcards are derived from `words` and sense tables. Learned state lives on `words.learned_at`. Study rounds live in `learning_study_rounds` and `learning_study_round_words`. Adaptive selection state lives in `learning_selection_state`. Premium retention lives in `learning_retention`. Manual reactivation uses `learning_progress.reactivation_pending`. Learning lifecycle changes increment `words.learning_revision`. Eligibility changes increment `words.eligibility_revision` and `word_eligibility_state.revision`.

## Study rounds

Each account has one durable round per mode: `RANDOM` and `SPACED_REPETITION`. Delivery consumes a round position. The same `requestId` replays the original interaction. A new `requestId` skips an unassessed card. Skipped cards do not change statistics or schedules and stay consumed while other eligible unshown cards remain. After the round is exhausted, skipped cards may become eligible again. Assessed spaced cards are released so due reviews can return before the remaining new-word pool is exhausted.

Currently selectable cards are due failed retries, due ordinary reviews, new words, due retention reviews, and pending reactivation checks. Future reviews do not keep a round open. Newly eligible words join the current round when `eligibility_revision` is greater than the round watermark. Scope changes and new rounds insert every currently eligible word. Repeated `NO_DUE` requests do not rebuild the round.

## Random selection

Random mode uses the random round only. Learned, recycled, and inaccessible words fail the eligibility join. When at least two eligible words exist, the first card of a new round avoids the previous round's last word. Steady-state next-card selection reads the current round instead of counting the whole vocabulary first.

## Adaptive spaced repetition

Scheduling remains algorithm version `1`. Selection is algorithm version `2`. See ADR-022 and ADR-029.

Categories: `FAILED_RETRY`, `DUE_REVIEW`, `NEW_WORD`, `RETENTION_REVIEW`. Future reviews are not selected. Empty categories are skipped. Retention reviews share the due-review budget.

## Retention

Premium learned words receive retention checks. See ADR-030. Free learned words leave the study pool and do not enter retention selection.

## Assessment

Assessment stores an immutable relational snapshot for replay. Content-revision mismatch returns `LEARNING_CONTENT_CHANGED`. A learning-revision mismatch or a later assessment on the same word returns `LEARNING_INTERACTION_STALE`. Early successful practice preserves `scheduled_kind` and `next_review_at`. Delivery replay returns the stored `delivered_next_review_at`. New words and pending reactivation checks return `nextReviewAt` as null.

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

Delivered cards and assessments include additive `purpose`: `STANDARD` or `RETENTION`. Next-review timestamps are returned only for Premium membership.
