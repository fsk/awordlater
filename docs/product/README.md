# Product documentation

This directory is the authoritative product specification for AwordLater.

Read this index before implementing a feature. Current code remains the source of truth for **IMPLEMENTED** behavior. Approved future behavior is specified here and is not implemented until a later phase lands.

## Status vocabulary

| Status | Meaning |
|---|---|
| IMPLEMENTED | Present in the current backend |
| APPROVED | Accepted product rule for a future phase |
| PROPOSED | Suggested design, not yet accepted as final |
| OPEN | Unresolved decision |
| DEFERRED | Intentionally postponed |

Never treat APPROVED, PROPOSED, OPEN, or DEFERRED items as already implemented.

## Documents

| Document | Role |
|---|---|
| [product-vision.md](product-vision.md) | Product purpose and constraints |
| [feature-matrix.md](feature-matrix.md) | Free and Premium capabilities |
| [business-rules.md](business-rules.md) | Cross-cutting approved rules |
| [membership-and-subscriptions.md](membership-and-subscriptions.md) | Tiers, plans, lifecycle |
| [device-management.md](device-management.md) | Device limits and sessions |
| [multilingual-vocabulary.md](multilingual-vocabulary.md) | Language pairs and entries |
| [ai-assistant.md](ai-assistant.md) | AI-assisted completion |
| [flashcards-and-learning.md](flashcards-and-learning.md) | Practice, selection, learned words |
| [daily-challenge.md](daily-challenge.md) | Challenge eligibility and scoring |
| [notifications.md](notifications.md) | Study settings and reminders |
| [offline-learning.md](offline-learning.md) | Offline Premium behavior |
| [application-restrictions.md](application-restrictions.md) | Optional app restriction |
| [open-decisions.md](open-decisions.md) | OPEN and DEFERRED items |
| [requirement-traceability.md](requirement-traceability.md) | Requirement IDs |

Historical implementation records remain in [../architecture.md](../architecture.md), [../refactoring-progress.md](../refactoring-progress.md), and [../review/](../review/).

## Related documentation

- Current implementation: [../architecture.md](../architecture.md), [../api-contract.md](../api-contract.md)
- Target design: [../design/target-architecture.md](../design/target-architecture.md)
- Subscription design: [../design/subscription/README.md](../design/subscription/README.md)
- Gap analysis: [../design/current-state-gap-analysis.md](../design/current-state-gap-analysis.md)
- Roadmap: [../roadmap/README.md](../roadmap/README.md)
- ADRs: [../adr/README.md](../adr/README.md)

## Current implementation snapshot

The backend currently provides registration, login, logout, a single word collection, client-created reminder plans, and daily quotas of 10 word additions and 10 reminders. Premium is an `accounts.premium` boolean. See the gap analysis before changing those contracts.

Phase 8 will replace that boolean through a clean transition. Existing test Premium flags are not preserved. `GET /v1/me.premium` remains part of the public contract and will be derived from entitlements. Target subscription design: [../design/subscription/README.md](../design/subscription/README.md).
