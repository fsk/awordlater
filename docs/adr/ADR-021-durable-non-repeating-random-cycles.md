# ADR-021 Durable non-repeating random cycles

Status: APPROVED

## Context

Free and Premium flashcard practice requires non-repeating random selection. A word must not repeat until the eligible pool is exhausted. Cycle state must survive restart, logout, and multi-device use. Loading the full vocabulary or running `ORDER BY random()` on every request is not acceptable.

## Decision

Each account has one current random round in `learning_study_rounds`. Eligible words are inserted into `learning_study_round_words` with a persisted `selection_key`. V32 migrated the V29 random-cycle tables into these shared round tables. The next card is the unselected eligible row with the lowest key. Newly added eligible words join the current cycle through `INSERT ... ON CONFLICT DO NOTHING`. Exhaustion starts a new cycle and deletes the previous cycle rows. When at least two eligible words exist, the first card of a new cycle avoids the previous cycle's last word.

Eligibility stays in SQL: owned, not recycled, not learned, and language-pair accessible.

## Consequences

Storage is bounded to one cycle per account. Selection is O(log n) with the cycle pick index after the eligible set is materialized for the cycle. HTTP retries reuse `requestId` and do not advance the cycle.
