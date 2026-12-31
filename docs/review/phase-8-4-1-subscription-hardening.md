# Phase 8.4.1 subscription lifecycle hardening

Phase 8.4.1 corrects review findings R-32 through R-41. Public HTTP authorization still uses `accounts.premium` until Phase 8.5. Real Apple and Google integrations remain deferred. Mock-provider financial rules in this phase are development policy, not finalized commercial or legal policy.

## Resolution matrix

| Finding | Status | Correction |
|---|---|---|
| R-32 | RESOLVED | Purchase eligibility is evaluated before any provider charge. Ineligible requests do not create a blocking reservation. |
| R-33 | RESOLVED | Mock purchase identities are derived from the durable reservation UUID, not from `requestId`. |
| R-34 | RESOLVED | Persistent mock event identity no longer uses a process-local counter. Retries reuse reservation or operation identity. |
| R-35 | RESOLVED | Early renewal extends `expires_at` without moving entitlement `started_at` into the future. Scheduled plan changes stay pending until the billing boundary. |
| R-36 | RESOLVED | Refunds use the original payment currency and remaining refundable amount. The USD fallback was removed. |
| R-37 | RESOLVED | Cumulative partial refunds that equal the original payment apply full-refund entitlement consequences without inventing an extra monetary row. |
| R-38 | PARTIALLY_RESOLVED | Unclaimed expired ACCEPTED reservations can be released. Charged requests are recovered without a second charge. A claimed ACCEPTED reservation still blocks a different request ID until the original request is recovered. |
| R-39 | RESOLVED | Applied financial charges and refunds are unique by `(provider, provider_transaction_id)`. Equivalent duplicate notifications are ignored. |
| R-40 | RESOLVED | Cancelling an already expired subscription returns a conflict without writing subscription or history rows. |
| R-41 | RESOLVED | Mutation targets now include `PurchaseEligibilityPolicy` and `RefundAccountingPolicy` in addition to the previous inventory. |

## Purchase flow

```mermaid
sequenceDiagram
    participant Service as SubscriptionService
    participant Reservation as Purchase reservation
    participant Provider as MockPaymentProvider
    participant Apply as Event application
    Service->>Reservation: lock account, check eligibility, persist reservation
    Reservation-->>Service: commit
    Service->>Provider: purchase outside a database transaction
    Provider-->>Service: verified charge
    Service->>Reservation: persist CHARGED
    Service->>Apply: revalidate and apply
    Apply-->>Service: complete or reconciliation required
```

FREE accounts may buy MONTHLY, YEARLY, or LIFETIME. An occupying recurring grant may upgrade to LIFETIME. Duplicate recurring purchases and direct MONTHLY/YEARLY switches are rejected. Occupying LIFETIME rejects every new purchase. Expired occupying rows are reconciled before a new eligible purchase. Future-start occupying rows are not expired merely because they do not yet grant access.

A confirmed charge that cannot be applied is left `CHARGED` or `RECONCILIATION_REQUIRED`. It is not marked `FAILED`.

## Provider identity

Purchase request identity remains `(owner_id, request_id)`. Provider notification identity remains `(provider, provider_event_id)`. Financial payment identity is `(provider, provider_transaction_id)` for successfully applied charges.

Mock purchase identifiers use the reservation UUID: `pe-`, `ps-`, and `pt-` prefixes. The same reservation retry reproduces the same identities. Different accounts may reuse a request ID.

Process-local counters remain only for `chargeCount()` instrumentation.

## Early renewal

`started_at` remains the entitlement start. `current_period_start` tracks the confirmed billing period. An early successful renewal extends `expires_at` and does not create a Premium gap. A pending MONTHLY to YEARLY change remains MONTHLY until `pending_plan_effective_at`, even if payment confirmation arrived earlier. `EntitlementService` still resolves membership with one occupying subscription query and evaluates the effective plan at the requested time.

## Refunds

Original payment selection requires an APPLIED `PURCHASE_SUCCEEDED`, `LIFETIME_ACTIVATED`, or `RENEWAL_SUCCEEDED` row for the same provider transaction. Ignored, failed, refund, and foreign-account rows are not selected. An unresolved original payment stays unresolved and does not fall back to the currently occupying subscription.

If the mock full-refund event omits amount and currency, both values are derived from the original payment and cumulative successful refunds. An explicit full-refund amount must equal the remaining refundable balance.

`cumulativeRefund < originalPayment` keeps applicable rights. `cumulativeRefund == originalPayment` applies the same entitlement consequences as a full refund of that payment and keeps the provider event type `REFUND_PARTIAL`. `cumulativeRefund > originalPayment` is rejected.

A fully refunded historical recurring payment does not revoke a separately paid newer period. Attribution uses the latest APPLIED payment for that subscription, with `occurred_at`, `recorded_at`, and `id` as the deterministic order.

## Recovery

The mock reservation timeout is 15 minutes and is configurable as `awordlater.payment.mock.reservation-timeout`. An unclaimed ACCEPTED reservation past `reserved_until` may be released. A claimed or charged reservation is not discarded solely because time elapsed. `recoverPurchase` reapplies a persisted charged event without calling `provider.purchase` again.

There is no background scheduler in this phase.

## Database

V15 adds:

- `subscriptions.current_period_start timestamptz not null`, backfilled from `started_at`
- `subscription_purchase_requests.reserved_at`, `reserved_until`, `claimed_at`
- status `RECONCILIATION_REQUIRED`
- `uq_subscription_transactions_applied_charge`
- `uq_subscription_transactions_applied_refund`
- pending-plan check relaxed so a confirmed future period may extend `expires_at` past `pending_plan_effective_at`

V1–V14 were not edited. `accounts.premium` remains. The future drop is V18.

## SQL measurements

Measured by `SubscriptionLifecycleQueryCountIT` after the hardening changes:

| Operation | Prepared statements |
|---|---|
| Successful Monthly purchase | 23 |
| Rejected ineligible purchase | 6 |
| Completed request replay | 4 |
| Ordinary entitlement resolution | 1 |
| Grace after failed renewal | 7 |
| Renewal | 8 |
| Cancellation | 4 |
| Partial refund | 13 |
| Lifetime upgrade | 24 |
| Lifetime refund with restoration | 18 |

Entitlement resolution still issues one subscription SELECT. Provider communication is rejected when a Spring transaction is already active.

## Mutation testing

PIT generated 516 mutations and killed 506 (98%). `PurchaseEligibilityPolicy` killed 8/8. `RefundAccountingPolicy` killed 29/29. Orchestration classes remain outside the mutation profile and are covered by integration tests.

## Remaining limitations

- Mock exactly-once behavior is a development simulation. A real provider can still report an unknown outcome after a network failure.
- No scheduled reconciler runs in this phase. Recovery is an explicit service operation.
- A claimed ACCEPTED reservation is not released solely because `reserved_until` elapsed.
- Reservation-time stale occupancy reconciliation expires the row without writing `EXPIRED` history. Event application still writes that history.
- Purchase completion is a separate transaction after event application. A failed completion leaves the request `CHARGED` for `recoverPurchase`.
- Public HTTP authorization still uses `accounts.premium`.
- Real store prices, receipts, and legal refund policy remain open.
- OD-013, OD-021, OD-022, OD-023, OD-026, OD-030, and OD-031 remain OPEN. Mock cumulative-refund behavior is not commercial law.

## Phase 8.5 prerequisites

- Keep V1–V15 immutable.
- Drop `accounts.premium` only in V17 after public callers use `EntitlementService`.
- Do not treat mock refund or reservation policy as finalized store policy.
