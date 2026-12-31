# Phase 8.4 subscription lifecycle review

Reviewed implementation commit: `b34a5ab1f895a87edead42619206e72be8f70609`.

Phase 8.4 implements subscription lifecycle orchestration and a development-only mock payment provider, including Phase 8.3 review corrections R-25 through R-31. Public HTTP authorization still uses `accounts.premium` until Phase 8.5. Real Apple and Google integrations remain deferred.

## Review findings

| Finding | Status | Result |
|---|---|---|
| R-25 Duplicated Free quota configuration | RESOLVED | Defaults remain 10 / 10. `FreeQuotaAlignmentValidator` fails startup if `awordlater.usage.daily-limit` diverges from the membership Free quotas. `UsageService` still charges through `UsageProperties`. The legacy usage property is scheduled for removal in Phase 8.5. The two future business limits are not permanently coupled. |
| R-26 Explicit Premium feature allowlist | RESOLVED | `Feature.PREMIUM_ONLY` is the single allowlist. Premium snapshots grant exactly those six features. A new `Feature` value does not grant Premium access until the allowlist is reviewed. |
| R-27 Membership snapshot consistency | RESOLVED | Snapshot construction rejects Free grants with Premium features, unlimited quotas, AI access, or a paid product, and rejects Premium grants without a product or with Free-only numeric limits. Lifetime `validUntil` remains null. |
| R-28 Single occupying subscription query | RESOLVED | `findOccupyingByOwnerId` selects only `ACTIVE` and `GRACE_PERIOD` without `LIMIT 1`. Entitlement resolution remains one subscription query. Time validity stays in `grantsPremiumAt`. |
| R-29 Membership policy encapsulation | RESOLVED | `freeSnapshot` and `premiumSnapshot` are package-private. Unrelated features must not depend on `MembershipPolicy`. `EntitlementService` remains the application decision point. |
| R-30 Flyway failure assertion | RESOLVED | The invalid V12 fixture must fail with SQLSTATE `23514`. When PostgreSQL exposes the constraint name it must be `ck_subscriptions_terminal_auto_renew`. Flyway history stays at V12, V14 columns are absent, and a repaired fixture migrates to V14. |
| R-31 Membership configuration validation | RESOLVED | Free AI generations are hardcoded to 0. Challenge targets, positive limits, and offline durations are validated. Approved commercial values are unchanged. |

## Lifecycle

`SubscriptionService` orchestrates purchase, renewal, grace, cancellation, plan change, Lifetime upgrade, refund, restoration, and revocation. Provider calls happen outside database transactions. Event application locks the account, reconciles stale occupying rows, mutates subscription state, and appends immutable history.

```mermaid
flowchart TD
  request[Purchase or verified event] --> provider[PaymentProvider outside transaction]
  provider --> lock[Account lock]
  lock --> replay{Known provider event?}
  replay -->|same fingerprint| replayed[REPLAYED]
  replay -->|different fingerprint| conflict[EVENT_PAYLOAD_CONFLICT]
  replay -->|new| stale[Reconcile expired occupying row]
  stale --> apply[Apply lifecycle transition]
  apply --> history[Append history]
  history --> commit[Commit]
```

Approved Lifetime refund restoration is implemented: a full Lifetime refund restores the directly replaced recurring subscription when its original paid period is still valid and the grant was not separately refunded or revoked. Automatic renewal stays disabled. Original expiration is preserved.

## Provider architecture

`PaymentProvider` is the only payment abstraction. The operational provider is `MOCK`. No Apple, Google, Stripe, SDK, webhook, or public mock endpoint was added.

`VerifiedPaymentEvent` is the provider-neutral verified event. Fingerprint canonicalization is unchanged from Phase 8.2. Original payment references are stored separately and are not authentication.

Mock amounts `9.9900`, `79.9900`, and `199.9900` USD are synthetic test fixtures, not approved commercial prices.

## Mock environment restrictions

`awordlater.payment.mock.enabled` defaults to `false`. Mock grants and mock provider operations require both enablement and an exclusive `local` or `test` profile. `prod`, `production`, `staging`, unknown, default, and conflicting profiles fail closed. Entitlement resolution ignores MOCK grants when mock payments may not grant.

## Billing and grace

Mock billing uses UTC calendar months and years. The original `billing_anchor_at` is preserved so January 31 does not drift after February. Grace is exactly `Duration.ofHours(72)` from `expiresAt`. Access ends at `gracePeriodUntil`. No scheduler was added.

## Idempotency and ordering

Provider events are unique on `(provider, provider_event_id)`. Identical replays return `REPLAYED`. Conflicting payloads return `EVENT_PAYLOAD_CONFLICT`. The Phase 8.2 fingerprint canonical format is unchanged; original payment references are compared independently of that fingerprint so a reused event identifier cannot silently retarget another charge. Purchase requests are unique on `(owner_id, request_id)` and store the charged event so a retry does not create a second mock charge. Mock full-refund, renewal, and revocation notifications reuse deterministic event identifiers so a repeated service call is a replay rather than a second financial event.

A missing original payment or unknown provider subscription returns `UNRESOLVED` and does not consume the event. Stale renewals that would shorten a newer paid period are ignored. Duplicate unique-constraint failures roll back and resolve through a clean transaction.

## Database

V14: `V14__subscription_lifecycle_integrity.sql`.

- `subscriptions.billing_anchor_at`
- `subscriptions.replaces_subscription_id` with self, Lifetime, and owner-safe foreign key
- `subscription_transactions.original_transaction_id`
- `subscription_transactions.original_provider_transaction_id`
- `PREVIOUS_SUBSCRIPTION_RESTORED`
- `subscription_purchase_requests`

The future `accounts.premium` drop is V18 in Phase 8.5.

## Measured SQL counts

Measured with `SqlStatementCapture` prepared-statement counts on PostgreSQL 17 Testcontainers:

| Operation | Prepared statements | Notes |
|---|---|---|
| Successful initial purchase | 16 | Includes account lock, request row, subscription insert, history insert |
| Existing purchase replay | 2 | No second charge and no duplicate history insert |
| Ordinary entitlement resolution | 1 | One occupying subscription select |
| Grace entry | 7 | Lock, load, update, history |
| Recurring renewal | 7 | Lock, load, update, history |
| Cancellation | 4 | Lock, load, update, internal history |
| Partial refund | 8 | Original payment lookup and refund history |
| Monthly to Lifetime | 17 | Supersede, flush, Lifetime insert, history |
| Lifetime refund with restoration | 15 | Refund, restore previous grant, provider and internal history |

These are measured counts, not optimization claims.

## Remaining Phase 8.5 work

- Switch public authorization and `GET /v1/me.premium` to `EntitlementService`
- Remove `UsageService` dependence on the legacy Premium boolean and `awordlater.usage.daily-limit`
- Drop `accounts.premium` in V17
- Keep public payment endpoints out of production

OD-021, OD-022, OD-023, OD-026, OD-030, and OD-031 remain open where commercial or provider mapping is still unresolved. OD-025 is approved and implemented for the mock lifecycle.

Conservative mock policies used while those decisions remain open:

- Automatic renewal cancellation clears a pending Monthly↔Yearly change.
- Cancellation during grace is allowed; reversal still requires an active paid period.
- A full refund of a non-latest payment records the money without revoking the current grant.
- A partial Lifetime refund keeps Lifetime access and does not restore the previous recurring grant.
- A missing original payment returns `UNRESOLVED` and does not consume the event.

Remaining verification gaps that do not change the implemented mock rules: refund currency mismatch is enforced in `SubscriptionEventApplicator` but the mock provider always emits USD; a second Lifetime upgrade after restoration is supported by the replacement link model and is not a separate integration scenario; lifecycle rollback tests inject history-insert failures and do not separately force an optimistic-lock conflict.
