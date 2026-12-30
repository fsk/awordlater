# Domain model

Status: PROPOSED design on top of APPROVED product concepts.

## Distinct concepts

| Concept | Type | Persistence |
|---|---|---|
| MembershipTier | FREE, PREMIUM | Derived. Not stored. |
| SubscriptionPlan | MONTHLY, YEARLY, LIFETIME | `subscriptions.plan` |
| SubscriptionStatus | See below | `subscriptions.status` |
| Effective entitlement | MembershipSnapshot | Derived at read time from grants and `Clock` |
| Auto-renew preference | boolean | `subscriptions.auto_renew_enabled` |
| Payment outcome | transaction `status` | `subscription_transactions.status` |

Do not use one enum for all of these.

## Enums

```java
public enum MembershipTier { FREE, PREMIUM }

public enum SubscriptionPlan { MONTHLY, YEARLY, LIFETIME }

public enum SubscriptionProvider { MOCK } // APPLE and GOOGLE later, not now

public enum SubscriptionStatus {
  PENDING,
  ACTIVE,
  GRACE_PERIOD,
  EXPIRED,
  REVOKED,
  REFUNDED
}
```

FAILED belongs to a transaction outcome, not to subscription lifecycle. A failed purchase never grants Premium.

CANCELLED is not a subscription status. Disabling auto-renew leaves the row ACTIVE until the paid period ends (SUB-007).

PENDING is proposed for a purchase that has been accepted for processing but is not yet paid. Mock success can skip a long-lived PENDING row and insert ACTIVE directly. Keep PENDING only if implementation needs an in-flight purchase record. If unused, omit it from the first schema and add it later. Recommendation: include PENDING in the enum and check constraint so a later store integration does not need a status rewrite; mock success may still write ACTIVE immediately.

## Occupying versus terminal statuses

Occupying statuses, proposed unique per owner: `PENDING`, `ACTIVE`, `GRACE_PERIOD`.

Terminal statuses: `EXPIRED`, `REVOKED`, `REFUNDED`.

A persisted occupying status is not sufficient for Premium. Entitlement also checks time boundaries (SUB-022).

## Validity

Half-open interval for a recurring grant:

```
started_at <= now < expires_at
```

At `now == expires_at` the paid period has ended. Grace, if applicable, uses:

```
expires_at <= now < grace_period_until
```

Lifetime: `expires_at` is null. Valid while status is ACTIVE and `revoked_at` is null, unless a refund transition has moved the row to REFUNDED.

## Entity inheritance

PROPOSED:

- `SubscriptionEntity` extends `VersionedEntity` because lifecycle rows are updated and need optimistic locking.
- `SubscriptionTransactionEntity` extends `BaseEntity` only. History is append-only. No `updated_at`. No `@Version`.

Ownership uses `owner_id`, matching `sessions`, `words`, `plans`, and `usage_daily`. Do not introduce `account_id` for the same relationship.

No bidirectional JPA collections on `AccountEntity`. Store `owner_id` as a UUID column, as current child entities do.

## Behavior-oriented methods

Illustrative, not source files:

```java
public class SubscriptionEntity extends VersionedEntity {
  public boolean isLifetime() { return plan == SubscriptionPlan.LIFETIME; }

  public boolean isWithinPaidPeriod(Instant now) {
    return !now.isBefore(startedAt) && (expiresAt == null || now.isBefore(expiresAt));
  }

  public boolean isWithinGrace(Instant now) {
    return gracePeriodUntil != null
        && !now.isBefore(expiresAt)
        && now.isBefore(gracePeriodUntil);
  }
}
```

No public setters. No `@Data`. Protected JPA constructor. Controlled builder. Constructor injection in services.

## Feature and limits

Boolean `Feature` values and numeric `MembershipLimits` are defined in [04-entitlement-resolution.md](04-entitlement-resolution.md). Unlimited is an explicit flag, not `Integer.MAX_VALUE`.

## What is not modeled

- No membership table
- No per-feature entitlement rows
- No plan catalog table
- No LEGACY provider
- No persisted `accounts.premium` after Phase 8.5
