# ADR-024 Learning progress and history

Status: APPROVED

## Context

Learning needs durable progress, history, and study interactions without copying vocabulary content.

## Decision

`words.learned_at` is the learned-state authority so the word package does not depend on learning.

`learning_progress` stores one row per studied word: recall level, counters, last outcome, next review, and algorithm version.

`learning_interactions` stores delivery and assessment identity.

`learning_history` stores immutable outcomes. Flashcard rows reference the interaction. Objective rows use a null interaction id.

`learning_objective_days` uniquely records `(owner_id, word_id, local_date)`.

Ordinary edits keep history. Recycle excludes the word from study and keeps history. Permanent deletion cascades learning rows with the word. Existing vocabulary is not backfilled with fabricated history.

## Consequences

Flashcards are derived from vocabulary. One vocabulary entry remains one flashcard.
