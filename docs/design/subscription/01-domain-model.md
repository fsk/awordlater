# Domain model

Status: persistence enums and entities IMPLEMENTED in Phase 8.2. MembershipTier, Feature, and entitlement snapshots remain PROPOSED until Phase 8.3.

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
  REFUNDED,
  SUPERSEDED
}

public enum SubscriptionEventOrigin { PROVIDER, INTERNAL }
```

FAILED belongs to a transaction outcome, not to subscription lifecycle. A failed purchase never grants Premium.

CANCELLED is not a subscription status. Disabling auto-renew leaves the row ACTIVE until the paid period ends (SUB-007).

PENDING is retained for a purchase that has been accepted for processing but is not yet paid. Mock success can skip a long-lived PENDING row and insert ACTIVE directly. PENDING does not grant Premium and does not occupy the active entitlement slot. Purchase-request idempotency is implemented in `subscription_purchase_requests`. Abandoned in-flight `ACCEPTED` requests still block a different request identifier until the original request is retried or failed.

## Occupying versus terminal statuses

Occupying statuses, unique per owner: `ACTIVE`, `GRACE_PERIOD`.

PENDING does not occupy the entitlement slot and does not grant Premium.

Terminal statuses: `EXPIRED`, `REVOKED`, `REFUNDED`, `SUPERSEDED`.

SUPERSEDED means a previously valid recurring subscription was replaced before its original billing period ended. It is not REFUNDED, REVOKED, or naturally EXPIRED.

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

IMPLEMENTED:

- `SubscriptionEntity` extends `VersionedEntity` because lifecycle rows are updated and need optimistic locking.
- `SubscriptionTransactionEntity` extends `BaseEntity` and is `@Immutable`. History is append-only. No `updated_at`. No `@Version`.

Ownership uses `owner_id`, matching `sessions`, `words`, `plans`, and `usage_daily`. Do not introduce `account_id` for the same relationship.

No bidirectional JPA collections on `AccountEntity`. Store `owner_id` as a UUID column, as current child entities do.

## Behavior-oriented methods

Illustrative, not source files:

```java
public class SubscriptionEntity extends VersionedEntity {
  public boolean isLifetime() { return plan == SubscriptionPlan.LIFETIME; }

  public boolean grantsPremiumAt(Instant at) {
    return switch (status) {
      case ACTIVE -> isWithinPaidPeriod(at);
      case GRACE_PERIOD -> isWithinPaidPeriod(at) || isWithinGrace(at);
      case PENDING, EXPIRED, REVOKED, REFUNDED, SUPERSEDED -> false;
    };
  }
}
```

`isWithinPaidPeriod` and `isWithinGrace` are private helpers. Occupying the uniqueness slot is not Premium proof. `EntitlementService` grants Premium from a covering applied payment period, or from a valid grace window. Lifecycle envelope timestamps do not grant access during an unpaid gap.

No public setters. No `@Data`. Protected JPA constructor. Controlled builder. Constructor injection in services.

## Feature and limits

Boolean `Feature` values and numeric `MembershipLimits` are defined in [04-entitlement-resolution.md](04-entitlement-resolution.md). Unlimited is an explicit flag, not `Integer.MAX_VALUE`.

## What is not modeled

- No membership table
- No per-feature entitlement rows
- No plan catalog table
- No LEGACY provider
- No persisted `accounts.premium` after Phase 8.5
