# Test strategy

Status: persistence, entitlement, lifecycle, mock isolation, membership API, concurrency, and restart-recovery tests are IMPLEMENTED through Phase 8.6. Phase 8.7 is not started.

Use existing conventions: JUnit, Testcontainers PostgreSQL, injected `Clock`, SQL capture utilities, ArchUnit, `./mvnw clean verify`.

Add tests in the same subphase as the behavior. Phase 8.6 repeats and extends them; it is not the first test phase.

## Unit tests

| Area | Examples |
|---|---|
| Membership resolution | Free with no rows; Premium from ACTIVE Monthly; stale ACTIVE after `expires_at` is Free |
| Feature availability | FREE has no Premium features; PREMIUM has the boolean set |
| Numeric limits | Free 10/10/1/1/1; Premium unlimited additions; AI 50; remaining `max(0, limit-used)` |
| Lifecycle | Each approved transition in the matrix |
| Validity boundaries | `now == expires_at` ends paid access; `now == grace_period_until` ends grace |
| Grace | 72 hours; repeated failure does not extend; Lifetime never enters grace |
| Cancellation | Access remains until period end; reversal restores auto-renew |
| Product transition | Monthly↔Yearly pending until boundary; Lifetime immediate |
| Lifetime restrictions | Second purchase rejected |
| Refund | Full refund recalculates; remaining grant keeps Premium |
| Invalid transitions | Failed purchase does not grant; voluntary non-renewal skips grace |
| Provider classification | Duplicate event; failed payment outcome stays on the transaction |

## Phase 8.2 implemented persistence tests

- `SubscriptionEntityTest`, `SubscriptionTransactionEntityTest`, `SubscriptionEventFingerprintTest`
- `SubscriptionPersistenceIT`, `SubscriptionConstraintIT`, `SubscriptionTransactionPersistenceIT`
- `SubscriptionReplacementIT`, `SubscriptionConcurrencyIT`, `SubscriptionRollbackIT`

## Phase 8.3 implemented entitlement tests

- `ProviderIdentifierTest`, `SubscriptionMoneyTest`, `UsageLimitTest`, `MembershipLimitsTest`, `MembershipSnapshotTest`
- `MembershipPolicyTest`, `EntitlementServiceTest`
- `EntitlementResolutionIT`, `EntitlementQueryCountIT`, `EntitlementConcurrencyIT`
- `MembershipPolicyConfigurationIT`, `SubscriptionIntegrityMigrationIT`
- `FlywaySchemaMigrationIT`, `FlywayUpgradeIT`
- Architecture rules for shared/`subscription` boundaries and history repository deletes

## Integration tests

| Area | Examples |
|---|---|
| Flyway from V9 schema | Apply V10+ on a database that already has V1–V9 |
| Empty database | Apply V1 through latest |
| Hibernate validate | After 8.2 with premium column present; after 8.5 without it |
| Persistence | Subscription and transaction rows round-trip |
| Unique constraints | Occupying grant; provider event id |
| Foreign keys | Unknown owner rejected; RESTRICT on delete |
| Check constraints | Lifetime expiry null; amount/currency pairing |
| Mock isolation | Disabled by default |
| `GET /v1/me` | JSON still contains boolean `premium` |
| Registration, login, logout | Unchanged |
| Quota accounting | Free caps; Premium unlimited; counters survive downgrade |
| Plan replay | Same client plan id still idempotent |

No Premium backfill integration test.

## Concurrency tests

- Concurrent duplicate purchase events
- Concurrent duplicate renewal events
- Concurrent conflicting payloads for one event id
- Concurrent purchase and cancellation
- Concurrent membership change and usage charge
- Word addition while a subscription expires
- Plan creation while membership downgrades

## Rollback tests

- Subscription insert failure
- Transaction history insert failure
- Entitlement-affecting transaction failure
- Constraint violation
- Quota charge failure after entitlement resolution

## Security tests

- Mock enabled in production fails startup
- Conflicting profiles fail startup
- Authenticated user cannot self-assign Premium
- Cross-account subscription access denied
- Duplicate provider event grants once
- Revoked grant denies Premium
- Expired grant denies Premium even if status is still ACTIVE

## Architecture tests

- Controllers do not call repositories
- `subscription` package participates in cycle checks
- Shared still does not depend on feature packages, including `subscription`
- Mappers use `CentralMapperConfig`
- No public entity setters
