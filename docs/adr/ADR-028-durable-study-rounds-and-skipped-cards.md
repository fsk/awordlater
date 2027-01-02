# ADR-028 Durable study rounds and skipped cards

Status: APPROVED

## Context

Flashcard navigation may advance without an assessment. Random and spaced modes both need account-wide, restart-safe round state. A skipped card must not change statistics or the spaced-repetition schedule.

## Decision

Each account has one durable study round per mode in `learning_study_rounds` and `learning_study_round_words`. Delivery consumes the card's round position. The same `requestId` replays the original interaction and does not consume another position. A new `requestId` skips an unassessed card. Skipped cards stay consumed until the current round is exhausted, unless the round contains only one eligible word. Assessed spaced cards are released back into the current round so later due reviews are not trapped behind remaining new words. Random and spaced rounds stay isolated by mode.

Newly eligible words join the current round through `words.eligibility_changed_at` and the round `synced_at` watermark. A language or membership scope change resynchronizes from the epoch watermark.

## Consequences

Skipped cards do not increment remembered or forgotten counts, do not write assessment history, and do not advance or reset the schedule. Round state survives restarts, device changes, and multiple backend instances. Random cycle tables from V29 are migrated into the shared round tables.
