# ADR-009: Payment-period subscription coverage

Status: APPROVED

## Context

Phase 8.4.2 stored one coverage gap on the subscription row. A subscription can have an arbitrary number of disconnected paid periods after refunds and later renewals. Numbered gap columns cannot represent that history.

## Decision

Applied payment transactions are the authoritative source of purchased coverage. Each purchase, renewal, and lifetime activation stores coverage bounds and the purchased plan. Refunds attach to the original payment. Entitlement reads the occupying subscription and at most one covering payment period. A valid 72-hour renewal-failure grace window remains a separate entitlement path.

`coverage_gap_start_at` and `coverage_gap_end_at` are removed. No JSONB coverage collection is introduced. A dedicated coverage table is not introduced because the financial ledger already stores the period.

## Consequences

- Fully refunded periods cannot grant Premium.
- Future paid periods do not grant access before their start.
- Renewal does not restore a previously refunded period.
- Historical refunds do not clear an unrelated grace deadline.
- Refunds of expired or superseded subscriptions update financial history without reactivating those rows.
- Newly applied recurring and lifetime payments must include reconstructable coverage. V17 fails when existing applied payments cannot be reconstructed.
- Ordinary entitlement lookup issues one occupying subscription query and, when an occupying row exists, one covering-period query.
