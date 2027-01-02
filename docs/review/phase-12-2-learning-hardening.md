# Phase 12.2–12.6 learning and AI verification notes

This note records implemented behavior for independent review. Measurements belong in the performance documents after the verification run.

## Findings

| ID | Status | Evidence |
|---|---|---|
| R101 | RESOLVED | `LearningHardeningIT` 500-card round, skip, replay, one-word reuse; `LearningRestartIT` continues a spaced round |
| R102 | RESOLVED | 2,000 new words, 50 overdue reviews, 10 failed retries; adaptive selector visits all three categories |
| R103 | RESOLVED | Concurrent spaced next of 3, 10, and 20; `LearningMultiInstanceIT` and request-id replay |
| R104 | RESOLVED | Meaning, synonym, and word edits reject unassessed interactions with 409 |
| R105 | RESOLVED | Replay keeps the original snapshot after a later success or failure |
| R106 | PARTIALLY_RESOLVED | Prepared SQL stays at 16 from 100 to 100,000 words. The 10,000-word percentile loop was contaminated. See `docs/performance/phase-12-results.md` |
| R107 | RESOLVED | Cross-account progress insert returns SQLSTATE 23503 and `fk_learning_progress_owner_word` |
| R108 | RESOLVED | Early remembered practice keeps `FAILED_RETRY` |
| R109 | RESOLVED | History stores scheduling version `1` |
| R110 | RESOLVED | Objective source replay, account timezone, recycled-word rejection |
| R93 | RESOLVED | Cache hit: 19 prepared statements, 1 freshness query, 0 meaning queries |
| R97 | RESOLVED | `AiGenerationCoordinatorWaitTest` |
| R98 | PARTIALLY_RESOLVED | Two-instance generation, language pairs, lease takeover, and provider failure passed. Not every listed failure mode has its own two-instance test |
| R100 | RESOLVED | 10,000 and 100,000 dictionary lookups use `uq_shared_dictionary_entries_key` |

## Assumptions

- Adaptive thresholds and weights are version `2` implementation assumptions.
- Recurring 90-day retention and Premium resumption are implementation assumptions.
- V34 backfill uses `learned_at + interval '30 days'` rather than account-local calendar arithmetic.
- Historical assessments without snapshots are not reconstructed.
