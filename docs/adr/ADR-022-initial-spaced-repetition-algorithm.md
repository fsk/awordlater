# ADR-022 Initial spaced repetition algorithm

Status: APPROVED as a working implementation of OD-002

## Context

Premium users need backend-owned spaced repetition. OD-002 left the formula open. The product asked for a simple deterministic interval policy, not a scientific or personalized model.

## Decision

Algorithm version `1` uses successful-recall intervals of 1, 3, 7, 14, 30, 60, and 90 days. The maximum interval is 90 days. Intervals preserve the account-local wall-clock time across DST by adding calendar days in the account zone.

`NOT_REMEMBERED` records the failure, resets the recall level to 0, and schedules a retry 10 minutes later. Historical success counts are kept.

If `now` is before `next_review_at`, a `REMEMBERED` assessment is early practice: counts update, but the recall level and due time stay unchanged.

Clients cannot submit recall levels or next-review timestamps. Random-mode assessments also update this schedule so Premium progress survives mode changes.

Selection priority is: due failed retries, then new words without progress, then other due reviews. New words are preferred over overdue reviews to prevent starvation. If nothing is due, the API returns `NO_DUE` and the earliest next review time. Future reviews are not advanced just because another card was requested.

## Consequences

The policy is replaceable by version. Historical assessments keep the algorithm version that produced them. This is not claimed to be an optimized learning algorithm.
