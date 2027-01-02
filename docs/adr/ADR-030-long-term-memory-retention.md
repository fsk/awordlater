# ADR-030 Long-term memory retention

Status: APPROVED

## Context

Learned words leave the normal study pool. Premium users need later retention checks without treating a skip as failure.

## Decision

`words.learned_at` remains the learned-state authority. Premium retention state lives in `learning_retention`.

- First check: 30 local days after `learned_at`
- After the first success: 60 local days
- After later successes: 90 local days, then every 90 local days

A successful retention assessment keeps learned status and advances the stage from the actual assessment time. A failed assessment removes learned status, preserves historical counters, resets recall to 0, and schedules a 10-minute retry. Skipping a retention card does not fail the word.

When Premium expires, retention scheduling becomes inactive and existing progress is preserved. When Premium returns, overdue checks become eligible again. Missed intervals are not collapsed into synthetic assessments.

Words learned while Free keep `learned_at`. Retention rows are created at learn time so Premium activation does not require a synchronous account-wide rewrite. The recurring 90-day interval and Premium resumption behavior are documented implementation assumptions.

## Consequences

Free learned words stay out of random and spaced selection and remain visible in vocabulary. Retention cards use the existing assessment endpoint with additive `purpose=RETENTION`.
