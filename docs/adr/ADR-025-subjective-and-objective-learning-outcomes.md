# ADR-025 Subjective and objective learning outcomes

Status: APPROVED as a working implementation of OD-003

## Context

Flashcard Remembered / Did not remember are self-assessments. The five-day learned suggestion requires objectively correct answers.

## Decision

Flashcard assessments write `SELF_ASSESSMENT` history and do not count toward the suggestion.

Trusted objective correctness is recorded only by internal `ObjectiveOutcomeService.recordCorrect`. There is no public `{ "correct": true }` API.

Daily Challenge and notifications are not implemented in this phase. They may call the internal recorder later.

## Consequences

Self-reported recall is never presented as measured accuracy.
