# Concurrency and idempotency

Status: PROPOSED. Existing account locking and quota atomicity must be preserved.

## Current guarantees

IMPLEMENTED:

- Word and plan writes lock the account row through `AccountLockService`.
- Plan creation locks once; reminder charging reuses that lock.
- Quota updates use a native upsert on `usage_daily`.
- Lock order today: accounts → usage_daily → business rows.

## Proposed lock order

```
accounts
  → subscriptions
    → subscription_transactions
      → usage_daily
        → words / plans / other business rows
```

Always lock the account first. Then lock occupying subscription rows for that owner. Insert history after the subscription change. Charge usage only after entitlement is resolved under the same account lock.

Do not lock a subscription and then the account. Do not take the account lock twice in one transaction; `AccountLockRepository` already skips a held write lock. Do not use JVM `synchronized` or distributed locks. Do not keep a database transaction open during an external provider call.

Provider verification happens before the write transaction, or in a short read. The write transaction then re-checks idempotency and state.

## Deduplication source of truth

`uq_subscription_transactions_provider_event` on (`provider`, `provider_event_id`) is the source of truth.

External systems may deliver at least once. The application provides idempotent business effects:

1. Begin transaction and lock the account.
2. Insert the history row.
3. If the unique event key conflicts and the stored payload matches, return the already applied result.
4. If the unique event key conflicts and the payload differs, fail closed and do not mutate the subscription (OD-026).
5. Apply the lifecycle change only when the insert is new.

Do not claim exactly-once delivery.

## Race handling

| Race | Handling |
|---|---|
| Identical events concurrently | Unique event key; one insert wins; the other observes the applied event |
| Same event id, conflicting payload | Reject; no second mutation |
| Two simultaneous purchases | Account lock plus occupying unique index; loser gets conflict |
| Purchase versus cancellation | Account lock serializes; later operation sees committed state |
| Renewal versus expiration | Time check uses `Clock` under the lock; renewal may restore ACTIVE if still allowed |
| Refund versus renewal | Serialize; recalculate entitlement after both attempts |
| Upgrade versus quota charge | Same account lock; charge uses the snapshot resolved in that transaction |
| Downgrade versus word creation | Same; Free limits apply to the charge; counters stay monotonic |
| Duplicate refund | Event id uniqueness |
| Out-of-order delivery | Reject stale events that would rewind a newer applied state (OD-026) |
| Failed transaction | Full rollback; no partial Premium grant |

## Sequence: successful purchase

```mermaid
sequenceDiagram
  participant Mock as MockPaymentProvider
  participant Sub as SubscriptionService
  participant DB as PostgreSQL
  Mock->>Sub: verified purchase event
  Sub->>DB: lock account
  Sub->>DB: insert subscription ACTIVE
  Sub->>DB: insert transaction PURCHASE_SUCCEEDED
  Sub->>DB: commit
  Sub-->>Mock: applied
```

## Sequence: duplicate provider event

```mermaid
sequenceDiagram
  participant Provider
  participant Sub as SubscriptionService
  participant DB as PostgreSQL
  Provider->>Sub: event E1
  Sub->>DB: insert E1 and apply
  Provider->>Sub: event E1 again
  Sub->>DB: unique conflict on provider event id
  Sub-->>Provider: already applied, no second grant
```

## Sequence: failed renewal and grace

```mermaid
sequenceDiagram
  participant Provider
  participant Sub as SubscriptionService
  participant Ent as EntitlementService
  Provider->>Sub: renewal failed
  Sub->>Sub: set GRACE_PERIOD once
  Ent->>Ent: now < grace_period_until => Premium
  Provider->>Sub: renewal failed again
  Sub->>Sub: append failure, keep original grace end
  Ent->>Ent: now >= grace_period_until => recalculate
```

## Sequence: membership change and quota charge

```mermaid
sequenceDiagram
  participant Word as WordService
  participant Usage as UsageService
  participant Ent as EntitlementService
  participant DB as PostgreSQL
  Word->>Usage: charge addition
  Usage->>DB: lock account
  Usage->>Ent: resolve under same transaction
  Ent-->>Usage: Free or Premium limits
  Usage->>DB: upsert usage_daily if charge allowed
  Usage->>DB: commit
```

If Premium expires during the request, the locked resolution uses `Clock` at charge time. Counters are not reset.
