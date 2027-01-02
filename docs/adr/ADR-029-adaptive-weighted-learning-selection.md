# ADR-029 Adaptive weighted learning selection

Status: APPROVED

## Context

Premium spaced repetition previously selected failed retries, then every new word, then ordinary due reviews. A large new-word pool could starve scheduled reviews.

## Decision

Selection policy is separate from scheduling policy. The backend chooses a profile from durable progress and the latest 50 subjective assessments, then uses smooth weighted round-robin with persisted per-account state.

Profiles and baseline weights:

- `NEW_USER`: failed 0, review 0, new 100
- `NORMAL`: 30 / 40 / 30
- `HIGH_FAILURE`: 50 / 30 / 20
- `REVIEW_BACKLOG`: 20 / 60 / 20
- `HIGH_SUCCESS`: 10 / 40 / 50

Precedence: `NEW_USER` when no established progress exists and no due reviews need servicing; otherwise `HIGH_FAILURE` when at least 10 assessments exist and success is below 60%; otherwise `REVIEW_BACKLOG` when at least 20 due reviews exist and the backlog is at least `max(10, recentAssessments)`; otherwise `HIGH_SUCCESS` when at least 10 assessments exist and success is at least 90%; otherwise `NORMAL`.

Empty categories are removed and remaining weights are used as-is when their sum is positive. Retention reviews share half of the review weight when available. Future reviews are never selected. Selection algorithm version is `2`. Scheduling remains version `1`.

These thresholds are versioned implementation assumptions, not scientifically validated learning rules. Weights are not user-configurable.

## Consequences

Due failed reviews, ordinary reviews, and new words each receive bounded turns while they remain available. Free users keep unlimited random practice. Premium users keep random mode in addition to adaptive spaced repetition. No AI provider is invoked for selection.
