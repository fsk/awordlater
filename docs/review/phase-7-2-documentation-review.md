# Phase 7.2 documentation review resolution

This record captures Phase 7.2 corrections to the Phase 7.1 product documentation. It does not implement Phase 8.

HEAD inspected before edits: `ea951f34d71be567237237f2dafddaf2e5c5184d`.

## Resolution table

| Finding ID | Previous issue | Resolution | Affected documents | Remaining open decisions | Status |
|---|---|---|---|---|---|
| R-01 | Lifetime purchases could enter the recurring `ActivePaid` state. Grace or period expiry mapped directly to Free. Membership, product, status, and entitlement were mixed. | Conceptual diagram now separates those four concepts. Lifetime activates immediately, never enters grace, and never expires through recurring billing. Ending one grant recalculates entitlement instead of forcing FREE. | [../product/membership-and-subscriptions.md](../product/membership-and-subscriptions.md), [../design/subscription/03-lifecycle-and-transitions.md](../design/subscription/03-lifecycle-and-transitions.md) | OD-012, OD-021, OD-025, OD-030 | RESOLVED |
| R-02 | Docs required Premium backfill, preserved Premium test accounts, and a compatibility migration. | Clean transition approved. No backfill, synthetic Lifetime, LEGACY provider, dual-write, dual-read, or migration feature flags. MEM-008 superseded. Test accounts may lose Premium. `/v1/me.premium` preserved. | Membership spec, entitlement architecture, gap analysis, ADR-002, ADR-008, Phase 8 roadmap, traceability, AGENTS.md, conceptual data model | OD-010 for physical drop sequencing | RESOLVED |
| R-03 | `accounts.premium` remained a compatibility authorization input. Fallback such as `account.premium() \|\| subscription.isActive()` was still possible. | Subscriptions are the paid-rights source of truth. `EntitlementService` is the single application decision point. Impact inventory lists actual paths. | Entitlement architecture, ADR-002, [../design/subscription/08-existing-code-impact.md](../design/subscription/08-existing-code-impact.md) | Fresh entitlement lookup versus session projection | RESOLVED |
| R-04 | Downgrade versus daily counters was unspecified. | Membership changes never reset counters. Remaining quota uses `max(0, limit - used)`. Unlimited is explicit. Concurrent membership and usage need one transaction under the account lock. | Membership spec, business rules, entitlement architecture, concurrency design | OD-028 | RESOLVED |
| R-05 | Lifecycle open topics lived outside `open-decisions.md`. | OD-021 through OD-033 registered with problem, constraints, proposal, phase, and blocking flag. Existing IDs were not reused. | [../product/open-decisions.md](../product/open-decisions.md), membership spec | Those new OPEN items | RESOLVED |
| R-06 | Challenge unlock excluded learned words, so learning could remove access. | PR-003 records the proposed unlock/study/question/restriction distinction. Not marked APPROVED. | [../product/daily-challenge.md](../product/daily-challenge.md), open decisions, application restrictions cross-reference | OD-007, PR-003 | RESOLVED as PROPOSED clarification |

## Historical context preserved

Phase 7.1 required preserving existing Premium accounts (MEM-008) and a safe compatibility migration. That text remains visible as SUPERSEDED history. The currently approved direction is the clean transition in MEM-006 and MEM-009.

Phase 8.1 design proposals are recorded separately and are not converted into approved product rules by this review.
