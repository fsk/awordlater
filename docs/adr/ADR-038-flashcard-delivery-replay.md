# ADR-038 Flashcard delivery replay semantics

Status: APPROVED

## Context

The original spaced delivery returned `nextReviewAt`, while request replay passed null. New-word selection also exposed `created_at` as if it were a scheduled review time.

## Decision

A successful delivery persists the relational snapshot needed to reproduce the original response: interaction identity, word identity, mode, purpose, `delivered_next_review_at`, content revision, and learning revision. Replay returns the stored `nextReviewAt`. Full response DTOs are not serialized.

A new word without an established schedule returns `nextReviewAt` as null. Ordering still uses creation time and UUID internally. A pending reactivation also returns `nextReviewAt` as null until assessment.

Replay always re-evaluates account access, device authorization, membership, language access, and recycle state. Premium-only schedule fields stay hidden after entitlement loss. If the original educational content can no longer be reconstructed safely, delivery replay returns `409 LEARNING_CONTENT_CHANGED`. Completed assessment replay remains independent.

## Consequences

Identical `requestId` retries return the original delivery snapshot. Clients must not treat a new word's creation time as a due review.
