# Architecture decision records

No ADR convention existed before Phase 7.1. New records use this format:

- Identifier: `ADR-NNN`
- Status: APPROVED, PROPOSED, or SUPERSEDED
- Context, decision, consequences

ADRs record approved architectural decisions. They do not convert OPEN implementation choices into accepted ones.

| ADR | Title | Status |
|---|---|---|
| [ADR-001](ADR-001-backend-owned-business-rules.md) | Backend-owned business rules | APPROVED |
| [ADR-002](ADR-002-centralized-entitlement-resolution.md) | Centralized entitlement resolution | APPROVED |
| [ADR-003](ADR-003-subscription-lifecycle-and-history.md) | Subscription lifecycle and transaction history | APPROVED |
| [ADR-004](ADR-004-multilingual-vocabulary-modeling.md) | Multilingual vocabulary modeling | APPROVED |
| [ADR-005](ADR-005-shared-ai-dictionary-and-caching.md) | Shared AI dictionary and caching | APPROVED |
| [ADR-014](ADR-014-provider-independent-ai-generation.md) | Provider-independent AI generation | APPROVED |
| [ADR-015](ADR-015-independent-semantic-validation.md) | Independent semantic validation | APPROVED |
| [ADR-016](ADR-016-shared-dictionary-content-versioning.md) | Shared dictionary content versioning | APPROVED |
| [ADR-017](ADR-017-postgresql-generation-coordination.md) | PostgreSQL generation coordination | APPROVED |
| [ADR-018](ADR-018-ai-quota-reservation.md) | AI quota reservation | APPROVED |
| [ADR-019](ADR-019-personal-vocabulary-isolation.md) | Personal vocabulary isolation | APPROVED |
| [ADR-020](ADR-020-ai-content-quality-reporting.md) | AI content quality reporting | APPROVED |
| [ADR-006](ADR-006-postgresql-notification-scheduling.md) | PostgreSQL-backed notification scheduling | APPROVED |
| [ADR-007](ADR-007-offline-entitlement-architecture.md) | Offline entitlement architecture | APPROVED |
| [ADR-008](ADR-008-clean-premium-transition.md) | Clean transition from `accounts.premium` | APPROVED |
| [ADR-009](ADR-009-payment-period-coverage.md) | Payment-period subscription coverage | APPROVED |
| [ADR-010](ADR-010-stable-renewal-operation-identity.md) | Stable renewal operation identity | PROPOSED |
| [ADR-011](ADR-011-device-installation-identity.md) | Device installation identity and limits | PROPOSED |
| [ADR-012](ADR-012-multilingual-vocabulary-api.md) | Versioned multilingual vocabulary API | SUPERSEDED by ADR-013 |
| [ADR-013](ADR-013-initial-public-api-consolidation.md) | Initial public API consolidation under /v1 | APPROVED |
| [ADR-021](ADR-021-durable-non-repeating-random-cycles.md) | Durable non-repeating random cycles | APPROVED |
| [ADR-022](ADR-022-initial-spaced-repetition-algorithm.md) | Initial spaced repetition algorithm | APPROVED |
| [ADR-023](ADR-023-learning-interaction-idempotency.md) | Learning interaction idempotency | APPROVED |
| [ADR-024](ADR-024-learning-progress-and-history.md) | Learning progress and history | APPROVED |
| [ADR-025](ADR-025-subjective-and-objective-learning-outcomes.md) | Subjective and objective learning outcomes | APPROVED |
| [ADR-026](ADR-026-cross-device-learning-consistency.md) | Cross-device learning consistency | APPROVED |
| [ADR-027](ADR-027-learned-word-suggestion-semantics.md) | Learned-word suggestion semantics | APPROVED |
| [ADR-028](ADR-028-durable-study-rounds-and-skipped-cards.md) | Durable study rounds and skipped cards | APPROVED |
| [ADR-029](ADR-029-adaptive-weighted-learning-selection.md) | Adaptive weighted learning selection | APPROVED |
| [ADR-030](ADR-030-long-term-memory-retention.md) | Long-term memory retention | APPROVED |
| [ADR-031](ADR-031-assessment-replay-snapshots.md) | Assessment replay snapshots | APPROVED |
| [ADR-032](ADR-032-stale-interaction-and-content-revision.md) | Stale interaction and content revision | APPROVED |
| [ADR-033](ADR-033-learning-ownership-integrity.md) | Learning ownership integrity | APPROVED |
| [ADR-034](ADR-034-learning-algorithm-versioning.md) | Learning algorithm versioning | APPROVED |
| [ADR-035](ADR-035-memory-check-reactivation.md) | Memory-check-based manual reactivation | APPROVED |
| [ADR-036](ADR-036-learning-lifecycle-revision.md) | Learning lifecycle revision and stale interactions | APPROVED |
| [ADR-037](ADR-037-currently-selectable-round-exhaustion.md) | Currently selectable round exhaustion | APPROVED |
| [ADR-038](ADR-038-flashcard-delivery-replay.md) | Flashcard delivery replay semantics | APPROVED |
| [ADR-039](ADR-039-learning-selection-performance.md) | Learning selection performance strategy | APPROVED |
