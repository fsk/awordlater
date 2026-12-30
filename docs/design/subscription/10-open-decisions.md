# Subscription design open decisions

Authoritative OPEN list: [../../product/open-decisions.md](../../product/open-decisions.md). This file only indexes Phase 8 design items.

## Phase 8.2 schema outcomes

| ID | Topic | Phase 8.2 result |
|---|---|---|
| OD-010 | Physical schema | IMPLEMENTED as V10–V13. See [02-database-design.md](02-database-design.md). |
| OD-027 | Event versus transaction identity | IMPLEMENTED: unique `(provider, provider_event_id)`; `provider_transaction_id` is not globally unique. |
| OD-033 | Monetary precision | IMPLEMENTED as `NUMERIC(19,4)` and `VARCHAR(3)`. Java rejects scale above 4 and more than 15 integer digits. Currency minor units remain a provider concern. |
| OD-024 | Account deletion | Schema uses `ON DELETE RESTRICT`. Retention and privacy policy remain OPEN. |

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
