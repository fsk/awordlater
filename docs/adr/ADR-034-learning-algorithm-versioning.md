# ADR-034 Learning algorithm versioning

Status: APPROVED

## Context

Historical assessments must remain interpretable after selection or retention rules change.

## Decision

Three versions are stored separately:

- Scheduling algorithm version `1`: intervals 1/3/7/14/30/60/90 days and the 10-minute failed retry
- Selection algorithm version `2`: adaptive weighted category selection
- Retention algorithm version `1`: 30/60/90-day retention checks

New history rows store the versions that produced the decision. Algorithm upgrades do not rewrite existing history. Objective-only rows may leave versions null. Pre-V31 history keeps null versions rather than invented values.

## Consequences

`learning_progress.algorithm_version` remains the current scheduling version for the word. History is the immutable record of the version used at assessment time.
