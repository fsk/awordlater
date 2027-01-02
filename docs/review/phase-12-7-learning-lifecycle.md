# Phase 12.7–12.9 learning lifecycle verification notes

This note records implemented behavior for independent review. Measurements belong in `docs/performance/phase-12-results.md`.

## Findings

| ID | Status | Evidence |
|---|---|---|
| R111 | RESOLVED | Currently selectable exhaustion and `NO_DUE` reuse. `LearningLifecycleIT` |
| R112 | RESOLVED | `reactivation_pending` memory check. `LearningLifecycleIT`, `ReactivationPolicyTest` |
| R113 | RESOLVED | `learning_revision` stale rejection. `LearningLifecycleIT` |
| R114 | RESOLVED | PK eligibility pick and V40. 100,000-word random p95 11.308 ms |
| R115 | RESOLVED | `delivered_next_review_at` replay. `LearningLifecycleIT` |
| R116 | RESOLVED | New words return `nextReviewAt` null. `LearningLifecycleIT` |
| R117 | RESOLVED | `fk_learning_history_owner_word_interaction`. `LearningOwnershipIntegrityIT` |
| R118 | RESOLVED | V39 local-calendar correction for V34 first checks. `FlywayUpgradeIT` |
| R119 | RESOLVED | Unassessed legacy deliveries marked unverified. `FlywayUpgradeIT` |
| R120 | RESOLVED | `INSERT ... ON CONFLICT DO NOTHING`. Interaction insert failure rolls back selection |
| R121 | RESOLVED | `FlashcardService` orchestrates; selection moved to focused services |
| R98 | PARTIALLY_RESOLVED | Two-instance generation, restart, and account deletion covered. Not every listed failure mode has a dedicated two-instance assertion |
| R100 | RESOLVED | Existing reliability suite plus restart and deletion checks |
| R101 / R103 | RESOLVED | Concurrent next, three Premium devices, multi-instance rounds |
| R104 | RESOLVED | Meaning, antonym, example, and translation edits reject outstanding cards. Unchanged educational content keeps `content_revision` |
| R106 | RESOLVED | Prepared SQL stays at 17 from 100 to 100,000 words. See performance notes |
| R107 | RESOLVED | Cross-account and same-account/different-word history references rejected |
| R108 | RESOLVED | Early remembered and forgotten practice, due boundary, and failed-retry priority |
| R110 | RESOLVED | `ObjectiveOutcomeIntegrityIT` plus existing objective suites |

## Assumptions

- Pending reactivation deliveries expose `nextReviewAt` as null until assessment.
- V39 rewrites only active stage-0 rows whose next check still equals `learned_at + interval '30 days'`.
- Unverifiable outstanding legacy deliveries cannot change current learning state.
- Adaptive thresholds and retention intervals remain the Phase 12 working assumptions.
- Performance fixtures currently use new active words. Mixed learned, recycled, and scheduled distributions were not given a separate percentile loop.

Phase 13 Daily Challenge remains unimplemented.
