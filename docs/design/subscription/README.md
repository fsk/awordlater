# Subscription architecture

Phase 8.1 technical design. Status: PROPOSED unless a linked product rule is already APPROVED.

This directory is the implementation guide for membership, subscriptions, entitlements, mock payment, and the clean removal of `accounts.premium`. Product rules remain in [../../product/membership-and-subscriptions.md](../../product/membership-and-subscriptions.md). Do not treat this design as implemented.

## Documents

| Document | Role |
|---|---|
| [01-domain-model.md](01-domain-model.md) | Tiers, products, statuses, entities |
| [02-database-design.md](02-database-design.md) | Proposed tables, constraints, Flyway order |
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
- Flyway V1–V9 stay immutable. Next version after inspection: V10.
- Do not drop `accounts.premium` before Java, SQL, fixtures, and API derivation have moved.

## Recommended package

PROPOSED: `life.awordlater.subscription` owns subscriptions, membership resolution, and the mock provider. Do not create a separate membership package for two enums and one resolver.

## Phase 8.2 entry

Phase 8.2 may start only after this design is reviewed, especially OD-010, OD-027, and OD-033. Phase 8.2 must not drop `accounts.premium`.
