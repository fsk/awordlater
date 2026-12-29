# Phase 8 — Membership and subscriptions

## Objective

Replace the boolean Premium flag as the business source of truth with subscriptions and centralized entitlements, using a mock payment provider.

## Scope

- Subscription lifecycle
- Subscription transaction history
- EntitlementService
- Centralized feature checks
- Mock payment provider
- Premium migration strategy
- Grace period
- Cancellation and refund behavior

## Out of scope

Device limits, multilingual schema, AI, learning, challenge, notifications, offline packages, app restrictions, real Apple/Google billing, finalized prices, legal policy publication.

## Dependencies

Phase 7.1 documentation. Current `accounts.premium` and `GET /v1/me`.

## Expected database impact

New conceptual `subscriptions` and `subscription_transactions` tables via new Flyway files. Backfill existing Premium accounts. Do not edit V1–V9. Do not drop `accounts.premium` until compatibility review.

## Expected API impact

Preserve `GET /v1/me.premium`. New subscription endpoints require an approved contract. Mock endpoints must be environment-gated.

## Business invariants

MEM-001–MEM-008, SUB-001–SUB-019. Mock never grants Premium in production. Lifetime cannot stack another purchase while valid. Grace is 72 hours and does not extend on repeated failure.

## Unit tests

Lifecycle transitions, grace clock, entitlement resolution, refund recalculation, mock environment guard.

## Integration tests

Purchase, renewal failure, cancellation, refund, duplicate provider events, Premium backfill, `/v1/me` compatibility.

## Concurrency tests

Duplicate provider events, concurrent purchase and cancel, optimistic lock conflicts.

## Security considerations

Mock provider isolation, no production Premium grant from mock, no secrets in logs, idempotent event processing.

## Acceptance criteria

- Existing Premium accounts remain Premium.
- `/v1/me` still exposes `premium`.
- Free and Premium feature checks go through entitlement resolution.
- Mock provider covers the approved test scenarios in local/test only.
- Prices are not hardcoded as commercial truth.

## Outstanding decisions

OD-010, OD-011, OD-012, OD-013. Physical schema review.
