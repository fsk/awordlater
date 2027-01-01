# ADR-027 Learned-word suggestion semantics

Status: APPROVED

## Context

After objectively correct answers on five distinct local calendar days, the application should suggest marking a word as learned. It must never mark the word learned automatically.

## Decision

The suggestion is true when the word is not learned and at least five distinct objective local dates exist. Days need not be consecutive. Duplicate events on the same local date count once. Manual marking remains available before five days. Reactivating a learned word does not delete objective-day records, so a suggestion may appear again if the word is active and still has five days.

Dismissal is a client presentation concern. The backend continues to expose `learnedSuggested` until the word is learned or the objective-day count falls below five.

## Consequences

Suggestion never writes `learned_at`.
