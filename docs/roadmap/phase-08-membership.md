# Phase 8 — Membership and subscriptions

## Objective

Replace the boolean Premium flag as the business source of truth with subscriptions and centralized entitlements, using a mock payment provider.

## Scope

- Subscription lifecycle
- Subscription transaction history
- EntitlementService
- Centralized feature checks
- Mock payment provider
- Clean removal of `accounts.premium`
- Grace period
- Cancellation and refund behavior

## Out of scope

Device limits, multilingual schema, AI, learning, challenge, notifications, offline packages, app restrictions, real Apple/Google billing, finalized prices, legal policy publication, Phase 8.2+ implementation during documentation work.

## Dependencies

Phase 7.1 documentation and Phase 7.2 review fixes. Current membership uses subscriptions, `EntitlementService`, and `GET /v1/me.premium`. Design: [../design/subscription/README.md](../design/subscription/README.md).

## Subphases

Every implementation subphase must remain independently buildable and testable. Tests land with the code they verify. Phase 8.6 is additional verification, not the first introduction of automated tests.

| Subphase | Scope | Independently testable result |
|---|---|---|
| 8.1 | Architecture, domain, and database design | Documentation only. Complete. |
| 8.2 | Flyway subscription tables, entities, repositories | IMPLEMENTED. Schema applies; Hibernate validates; `accounts.premium` still present so current Java keeps compiling |
| 8.3 | EntitlementService and centralized membership resolution | IMPLEMENTED. Feature and limit resolution tests exist. `/v1/me.premium` remains derived from `accounts.premium` until Phase 8.5 |
| 8.4 | Subscription lifecycle and MockPaymentProvider | IMPLEMENTED. Lifecycle, grace, refund, restoration, and mock isolation tests exist. Public API remains unchanged until Phase 8.5 |
| 8.4.2 | Subscription financial consistency and concurrency hardening | IMPLEMENTED. Period-aware refunds, paid plan transitions, purchase attempt fencing, and financial event equivalence. Public API remains unchanged until Phase 8.5 |
| 8.4.4 | Final subscription corrections R60–R65 | IMPLEMENTED. Repurchase identity, effective plan validation, restart recovery, and entitlement-method cleanup |
| 8.5 | API integration, remaining service migration, drop `accounts.premium` | IMPLEMENTED. Public contract preserved; V18 drops the column; `EntitlementService` owns `/v1/me` and quotas |
| 8.6 | Concurrency, idempotency, security, and regression verification | IMPLEMENTED. Additional suites on the completed Phase 8 behavior. |
| 8.7 | Final architecture review, quality verification, documentation | IMPLEMENTED. R66–R71: independent quotas, stable renewal commands, cancellation versus confirmed payment, deterministic renewal tests, focused refund queries, and a single post-lock evaluation instant. |

### Column-drop sequencing

APPROVED recommendation:

- Do not drop `accounts.premium` in Phase 8.2.
- Phase 8.2 adds `subscriptions` and `subscription_transactions` only.
- Keep the boolean mapped until all Java usages have moved.
- Drop the column in Phase 8.5, in the same compatible step that removes the last mappings, native SQL references, projections, and fixture inserts.

The clean transition removes legacy compatibility mechanisms. It must not create an intentionally broken intermediate commit.

Phase 8.2 added `V10__create_subscriptions.sql`, `V11__create_subscription_transactions.sql`, and `V12__create_subscription_indexes.sql`. Phase 8.3 added `V13__strengthen_subscription_integrity.sql`. Phase 8.4 added `V14__subscription_lifecycle_integrity.sql`. Phase 8.4.1 added `V15__strengthen_subscription_financial_integrity.sql`. Phase 8.4.2 added `V16__associate_payment_coverage_and_purchase_attempts.sql`. Phase 8.4.3 added `V17__derive_coverage_from_payment_periods.sql`. Phase 8.5 added `V18__drop_accounts_premium.sql`. See [../design/subscription/02-database-design.md](../design/subscription/02-database-design.md).

## Expected database impact

New `subscriptions` and `subscription_transactions` tables via new Flyway files. Do not edit V1–V17. Do not backfill Premium. Phase 8.5 dropped `accounts.premium` in V18.

## Expected API impact

Preserve `GET /v1/me.premium`. New subscription endpoints require an approved contract and remain PROPOSED in Phase 8.1. Mock payment must not be a public production endpoint.

## Business invariants

MEM-001–MEM-007, MEM-009–MEM-011, SUB-001–SUB-022. MEM-008 is SUPERSEDED. Mock never grants Premium in production. Lifetime cannot stack another purchase while valid. Lifetime never enters grace. Grace is 72 hours and does not extend on repeated failure. Membership changes never reset daily usage counters.

## Unit tests

Lifecycle transitions, grace clock, entitlement resolution, refund recalculation, mock environment guard. Added in the subphase that introduces the behavior.

## Integration tests

Purchase, renewal failure, cancellation, refund, duplicate provider events, clean schema migration, `/v1/me` compatibility. No Premium backfill test.

## Concurrency tests

Duplicate provider events, concurrent purchase and cancel, membership change versus quota charge, optimistic lock conflicts.

## Security considerations

Mock provider isolation, no production Premium grant from mock, no secrets in logs, idempotent event processing, no user-submitted payment proof.

## Acceptance criteria

- Existing test Premium flags are not required to survive.
- `/v1/me` still exposes `premium`, derived from entitlement.
- Free and Premium feature checks go through entitlement resolution.
- Mock provider covers the approved test scenarios in local/test only.
- Prices are not hardcoded as commercial truth.
- Daily usage counters survive membership changes.

## Outstanding decisions

OD-011 through OD-013 and OD-021 through OD-026, OD-028 through OD-032 remain open for later phases. Phase 8.2 implemented the persistence schema for OD-010, OD-027, and OD-033. OD-024 retention policy remains OPEN; the schema uses RESTRICT.
