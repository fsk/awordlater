# Concurrency and idempotency

Status: persistence guarantees IMPLEMENTED in Phase 8.2. Entitlement reads IMPLEMENTED in Phase 8.3. Purchase orchestration, mock provider verification, request idempotency, and event conflict handling are IMPLEMENTED in Phase 8.4. Concurrency tests classify unique conflicts by SQLSTATE and constraint name.

## Current guarantees

IMPLEMENTED:

- Word and plan writes lock the account row through `AccountLockService`.
- Plan creation locks once; reminder charging reuses that lock.
- Quota updates use a native upsert on `usage_daily`.
- Current lock order: accounts → usage_daily → business rows.
- Subscription occupying uniqueness and provider-event uniqueness are enforced by PostgreSQL.
- Persistence tests prove that a failed history insert rolls back the subscription write in the same transaction.

## Target lock order

```
accounts
  → subscriptions
    → subscription_transactions
      → usage_daily
        → words / plans / other business rows
```

Always lock the account first. Then load occupying subscription rows for that owner. Do not lock a subscription and then the account. Do not take the account lock twice in one transaction. Do not use JVM `synchronized` or distributed locks. Do not keep a database transaction open during an external provider call. Do not use `REQUIRES_NEW` as a generic duplicate-event workaround.

Provider verification happens before the write transaction, or in a short read. The write transaction then re-checks idempotency and state.

A caller that loses a purchase claim waits with a read-only status lookup. The wait does not acquire the account write lock and does not keep a transaction open. The deadline is monotonic and bounded. Waiting uses exponential backoff from 10 ms to 100 ms. A timeout does not call the payment provider again. If the claim is rejected because the winner already recorded `COMPLETED`, `CHARGED`, or `RECONCILIATION_REQUIRED`, the waiter replays that stored result.

## Deduplication source of truth

`uq_subscription_transactions_provider_event` on (`provider`, `provider_event_id`) is the final guarantee.

An initial existence lookup is not sufficient for concurrency. External systems may deliver at least once.

If a duplicate constraint violation occurs:

- Do not continue using the failed PostgreSQL transaction.
- Roll back the failed transaction.
- Evaluate the existing event in a clean transaction when required.
- Compare `event_fingerprint`. Identical fingerprints are a legitimate duplicate. Different fingerprints are a conflicting reuse of the same event id.

Phase 8.2 tests the unique constraint and fingerprint persistence. Full provider-event orchestration remains Phase 8.4.

Do not claim exactly-once delivery.

## Successful purchase transaction flow

This is the required Phase 8.4 order. Phase 8.2 implements the persistence steps that the flow needs: account locking already exists; occupying lookup; expire / supersede transitions; `saveAndFlush` before a replacement insert; subscription insert; history insert.

1. Begin transaction.
2. Lock the account.
3. Read existing provider event identity.
4. Validate an existing event fingerprint if found.
5. Resolve existing occupying subscription records.
6. Apply required subscription transitions, including expiration reconciliation and Lifetime replacement.
7. Flush previous occupying records when PostgreSQL uniqueness requires it.
8. Persist the subscription.
9. Persist the immutable history entry.
10. Commit.

The subscription and historical event must commit atomically. If the final history insertion fails, subscription creation and related transitions roll back. Previously committed state remains.

Hibernate may INSERT a new subscription before flushing a pending UPDATE. Replacement and expiration reconciliation therefore flush the occupying row before inserting the successor. Unnecessary flushes are not added elsewhere.

## Race handling

| Race | Handling |
|---|---|
| Identical events concurrently | Unique event key; one insert wins |
| Same event id, conflicting fingerprint | Unique conflict; later service compares fingerprints and fails closed (Phase 8.4) |
| Two simultaneous occupying subscriptions | Occupying unique index; loser gets conflict |
| Expired ACTIVE still occupying | Purchase transaction marks EXPIRED, flushes, then inserts |
| Lifetime replacement | Mark SUPERSEDED, flush, insert Lifetime |
| Purchase versus cancellation | Account lock serializes in Phase 8.4 |
| Failed transaction | Full rollback; no partial grant |

## Sequence: successful purchase

```mermaid
sequenceDiagram
  participant Provider
  participant Sub as SubscriptionService
  participant DB as PostgreSQL
  Provider->>Sub: verified purchase event
  Sub->>DB: begin and lock account
  Sub->>DB: read provider event identity
  Sub->>DB: load occupying subscriptions
  Sub->>DB: expire or supersede if required
  Sub->>DB: flush occupying transitions
  Sub->>DB: insert subscription
  Sub->>DB: insert history
  Sub->>DB: commit
  Sub-->>Provider: applied
```

## Sequence: duplicate provider event

```mermaid
sequenceDiagram
  participant Provider
  participant Sub as SubscriptionService
  participant DB as PostgreSQL
  Provider->>Sub: event E1
  Sub->>DB: lock, insert subscription, insert E1, commit
  Provider->>Sub: event E1 again
  Sub->>DB: unique conflict on provider event id
  Sub->>DB: rollback failed transaction
  Sub->>DB: load existing fingerprint in a clean transaction
  Sub-->>Provider: already applied or conflict
```

## Sequence: failed renewal and grace

```mermaid
sequenceDiagram
  participant Provider
  participant Sub as SubscriptionService
  participant Ent as EntitlementService
  Provider->>Sub: RENEWAL_FAILED
  Sub->>Sub: persist one history row RENEWAL_FAILED / APPLIED
  Sub->>Sub: set GRACE_PERIOD once
  Ent->>Ent: now < grace_period_until => Premium
  Provider->>Sub: later RENEWAL_FAILED with a new event id
  Sub->>Sub: append that new event, keep original grace end
  Ent->>Ent: now >= grace_period_until => recalculate
```

One provider event produces one history row. Grace start is a subscription state change, not a second provider-backed history insert.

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

If Premium expires during the request, the locked resolution uses one evaluation instant captured after the account lock. Counters are not reset.

Renewal commands persist in `subscription_renewal_requests`. The same owner and `command_id` replay the captured billing period. Provider invocation stays outside the database transaction. Cancellation disables only unclaimed automatic charges. A confirmed authorized charge remains recoverable after later cancellation.
