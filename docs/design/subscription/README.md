# Subscription architecture

Phase 8.1 designed this directory. Phase 8.2 implemented the persistence foundation. Phase 8.3 implemented EntitlementService. Phase 8.4 through 8.4.4 implemented mock lifecycle, financial consistency, payment-period coverage, and final subscription corrections. Phase 8.5 removed `accounts.premium` and derived public membership from `EntitlementService`. New public subscription HTTP endpoints remain unapproved.

This directory is the implementation guide for membership, subscriptions, entitlements, mock payment, and the clean removal of `accounts.premium`. Product rules remain in [../../product/membership-and-subscriptions.md](../../product/membership-and-subscriptions.md). Persistence tables, entities, and repositories now exist. Do not treat later-phase services as implemented.

## Documents

| Document | Role |
|---|---|
| [01-domain-model.md](01-domain-model.md) | Tiers, products, statuses, entities |
| [02-database-design.md](02-database-design.md) | Implemented tables, constraints, Flyway order |
| [03-lifecycle-and-transitions.md](03-lifecycle-and-transitions.md) | Events, transition matrix, time semantics |
| [04-entitlement-resolution.md](04-entitlement-resolution.md) | EntitlementService, features, limits |
| [05-payment-provider.md](05-payment-provider.md) | Provider abstraction and mock isolation |
| [06-concurrency-and-idempotency.md](06-concurrency-and-idempotency.md) | Locks, deduplication, races |
| [07-api-proposal.md](07-api-proposal.md) | PROPOSED HTTP contracts |
| [08-existing-code-impact.md](08-existing-code-impact.md) | Current Premium boolean inventory |
| [09-test-strategy.md](09-test-strategy.md) | Future verification matrix |
| [10-open-decisions.md](10-open-decisions.md) | Design items still OPEN or PROPOSED |

## Approved constraints

- Modular monolith, feature packages, PostgreSQL, Spring Boot.
- No RabbitMQ, Kafka, Redis, Quartz, distributed locks, event sourcing, generic payment frameworks, generic entitlement engines, or a subscription microservice.
- No `subscription_plans`, `subscription_plan_features`, `account_entitlements`, or `membership_tiers` tables.
- Subscriptions are the paid-rights source of truth.
- EntitlementService is the single application decision point.
- Clean transition: no Premium backfill.
- Preserve `GET /v1/me.premium`.
- Use the injected `Clock`. Persist `Instant` / `timestamptz`.
- Flyway V1–V12 stay immutable. Phase 8.2 added V10–V12. Phase 8.3 added V13.
- Do not drop `accounts.premium` before Java, SQL, fixtures, and API derivation have moved.

## Recommended package

IMPLEMENTED package: `life.awordlater.subscription` owns persistence enums, entities, fingerprint helper, repositories, membership models, and `EntitlementService`. The mock provider remains a later phase. Do not create a separate membership package for two enums and one resolver.

## Phase 8.2 status

IMPLEMENTED: Flyway V10–V12, JPA entities, repositories, persistence tests. `accounts.premium` remains. Review resolutions: [../../review/phase-8-2-subscription-persistence.md](../../review/phase-8-2-subscription-persistence.md).

## Phase 8.3 status

IMPLEMENTED: V13 integrity corrections, membership models, `EntitlementService`. Review resolutions: [../../review/phase-8-3-entitlement-resolution.md](../../review/phase-8-3-entitlement-resolution.md). Phase 8.5 later derived public membership from this resolver.
