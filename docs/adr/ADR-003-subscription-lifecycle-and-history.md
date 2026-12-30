# ADR-003: Subscription lifecycle and transaction history

- Status: APPROVED
- Date: 2026-12-30

## Context

Paid access needs purchases, renewals, cancellations, grace, refunds, and provider events. There is no payment infrastructure yet.

## Decision

Store subscription lifecycle state separately from append-only subscription transactions. Process provider events idempotently with event identifiers and deduplication. Use a mock payment provider first, only in permitted local and test environments.

Approved mock-provider lifecycle, grace, and refund rules are specified in [../product/membership-and-subscriptions.md](../product/membership-and-subscriptions.md). Prices are not finalized.

Lifetime never enters recurring grace and never expires through recurring billing. Ending one subscription recalculates entitlement from remaining valid grants.

## Consequences

- History is retained when entitlements are recalculated.
- Real store events must later be reconciled with the mock policy.
- Legal termination and refund duties require review before commercial launch.
