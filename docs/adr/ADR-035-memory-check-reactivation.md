# ADR-035 Memory-check-based manual reactivation

Status: APPROVED

## Context

Removing learned status left some words with a progress row and no applicable schedule. Those words were neither new nor due, so they disappeared from study.

## Decision

Manual unlearn preserves historical recall level, success counts, and failure counts. It deactivates the current retention schedule, makes the word immediately eligible, and sets `learning_progress.reactivation_pending` with `scheduled_kind = REACTIVATION`.

The next applicable assessment is a memory check:

- `REMEMBERED` keeps a positive previous recall level, or starts at level 1 when no positive level exists. The next review is scheduled from the assessment time. The pending check is cleared.
- `NOT_REMEMBERED` resets the active recall level to 0, schedules a 10-minute retry, preserves historical counters, and clears the pending check.
- A skip leaves the check pending and follows the current study-round skip policy.

Repeated unlearn requests are idempotent. Unlearning a word that was never learned does not create a reactivation check. Free users may reactivate and receive the word through random study. Premium schedule fields stay hidden from Free users. Pending reactivation deliveries expose `nextReviewAt` as null until assessment.

Retention failure still removes learned status and schedules an active retry. It does not open a separate reactivation memory check.

## Consequences

Every accessible unlearned word has a classifiable eligibility state. Historical outcomes are not fabricated. The mechanism stays a persisted pending flag, not a second learning engine.
