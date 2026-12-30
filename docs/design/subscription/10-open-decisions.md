# Subscription design open decisions

Authoritative OPEN list: [../../product/open-decisions.md](../../product/open-decisions.md). This file only indexes Phase 8 design items.

## Blocks Phase 8.2 schema

| ID | Topic |
|---|---|
| OD-010 | Approve or revise the proposed physical schema |
| OD-027 | Confirm event-id uniqueness versus transaction-id uniqueness |
| OD-033 | Confirm `NUMERIC(12,2)` and currency checks |
| OD-024 | Confirm `ON DELETE RESTRICT` until deletion policy exists |

## Blocks Phase 8.4 lifecycle

| ID | Topic |
|---|---|
| OD-012 | Grace start instant and later provider mapping |
| OD-021 | Partial refund overlap |
| OD-022 | Clock versus provider timestamps |
| OD-023 | Purchase during pending plan change |
| OD-025 | Lifetime refund after recurring upgrade |
| OD-026 | Duplicate and out-of-order events |
| OD-029 | Simultaneous purchases |
| OD-030 | Recurring renewal after Lifetime |
| OD-031 | Cancel during grace |

## Blocks later commercial release

| ID | Topic |
|---|---|
| OD-011 | Prices |
| OD-013 | Statutory refunds |
| OD-032 | History retention and privacy |

## PROPOSED, not approved

PR-004 covers this directory. Implementation must not treat proposed status names, endpoints, or lock details as approved product law until review accepts them.

Phase 7.2 product decisions that are already APPROVED, including the clean Premium transition and non-resetting usage counters, are not reopened here.
