# Database design

Status: IMPLEMENTED for Phase 8.2 persistence, Phase 8.3 integrity corrections, Phase 8.4 lifecycle integrity, Phase 8.4.1 financial integrity, and Phase 8.5 removal of `accounts.premium`.

Highest previously applied migration: `V9__create_indexes.sql`. Phase 8.2 added V10–V12. Phase 8.3 added V13. Phase 8.4 added V14. Phase 8.4.1 added V15. Phase 8.4.2 added V16. Phase 8.4.3 added V17. Phase 8.5 added V18. V1–V17 remain unchanged.

Subscriptions, immutable transaction history, and purchase-request identity are persisted. No catalog, membership, or entitlement table is required.

## Naming

Use `owner_id` for the account foreign key. Current tables already use `owner_id`.

## `subscriptions`

`SubscriptionEntity` extends `VersionedEntity`.

| Column | PostgreSQL | Java | Null | Purpose |
|---|---|---|---|---|
| `id` | `uuid` | `UUID` | no | Primary key |
| `owner_id` | `uuid` | `UUID` | no | Account owner |
| `plan` | `varchar(16)` | `SubscriptionPlan` | no | MONTHLY, YEARLY, LIFETIME |
| `status` | `varchar(16)` | `SubscriptionStatus` | no | Lifecycle |
| `provider` | `varchar(16)` | `SubscriptionProvider` | no | MOCK |
| `provider_subscription_id` | `varchar(128)` | `String` | yes | Provider subscription identity |
| `started_at` | `timestamptz` | `Instant` | no | Lifecycle envelope start; not an entitlement source |
| `expires_at` | `timestamptz` | `Instant` | yes | Lifecycle envelope end; null for Lifetime |
| `auto_renew_enabled` | `boolean` | `boolean` | no | Renewal preference |
| `cancelled_at` | `timestamptz` | `Instant` | yes | When auto-renew was disabled |
| `grace_period_until` | `timestamptz` | `Instant` | yes | Exclusive grace end |
| `pending_plan` | `varchar(16)` | `SubscriptionPlan` | yes | Monthly↔Yearly target |
| `pending_plan_effective_at` | `timestamptz` | `Instant` | yes | When pending plan applies |
| `pending_plan_confirmed` | `boolean` | `boolean` | no | True after a paid future plan period is recorded |
| `revoked_at` | `timestamptz` | `Instant` | yes | Revocation instant |
| `refunded_at` | `timestamptz` | `Instant` | yes | Full-refund instant |
| `billing_anchor_at` | `timestamptz` | `Instant` | no | Original mock billing anniversary |
| `current_period_start` | `timestamptz` | `Instant` | no | Confirmed current billing-period start; V15 backfilled from `started_at` |
| `replaces_subscription_id` | `uuid` | `UUID` | yes | Directly replaced recurring grant |
| `created_at` | `timestamptz` | `Instant` | no | Audit |
| `updated_at` | `timestamptz` | `Instant` | no | Audit |
| `version` | `bigint` | `Long` | no | Optimistic lock |

`superseded_at` is omitted. SUPERSEDED status plus preserved `started_at` / `expires_at` and the later Lifetime history row already record replacement. A second timestamp would duplicate that history.

PENDING is retained so a later store integration can persist an in-flight purchase without a status rewrite. PENDING does not occupy the entitlement slot and does not grant Premium. Recurring PENDING rows still require a billing period in this schema. Phase 8.4 purchase-request idempotency uses `subscription_purchase_requests` rather than long-lived PENDING subscription rows.

### `subscriptions` constraints

- `pk_subscriptions` primary key (`id`)
- `uq_subscriptions_owner_id_provider` unique (`owner_id`, `id`, `provider`) — supports the composite history foreign key
- `fk_subscriptions_owner` foreign key (`owner_id`) references `accounts(id)` ON DELETE RESTRICT
- `ck_subscriptions_plan` `plan in ('MONTHLY','YEARLY','LIFETIME')`
- `ck_subscriptions_status` includes `SUPERSEDED`
- `ck_subscriptions_provider` `provider in ('MOCK')`
- `ck_subscriptions_provider_subscription_id` null, or 1–128 characters with no leading or trailing ASCII whitespace
- `ck_subscriptions_lifetime` Lifetime implies null expiry, `auto_renew_enabled = false`, and null grace, pending, and cancelled fields
- `ck_subscriptions_recurring_period` non-Lifetime rows require `expires_at is not null` and `expires_at > started_at`
- `ck_subscriptions_grace_status` GRACE_PERIOD implies recurring plan, non-null `expires_at`, non-null `grace_period_until`, and `grace_period_until > expires_at`
- `ck_subscriptions_grace_bounds` a present grace deadline requires a recurring plan, non-null `expires_at`, and `grace_period_until > expires_at`. Terminal rows may keep historical grace timestamps. Lifetime must not store grace.
- `ck_subscriptions_pending_plan` both pending columns null, or both present on an occupying recurring row, opposite Monthly/Yearly target, `pending_plan_effective_at <= expires_at`. V15 relaxed equality so an early confirmed renewal may extend `expires_at` past the pending boundary.
- `ck_subscriptions_cancelled` `cancelled_at` is null when `auto_renew_enabled = true`
- `ck_subscriptions_revoked` status `REVOKED` iff `revoked_at` is not null
- `ck_subscriptions_refunded` status `REFUNDED` iff `refunded_at` is not null
- `ck_subscriptions_superseded` SUPERSEDED implies recurring plan, auto-renew disabled, and no pending plan
- `ck_subscriptions_terminal_auto_renew` EXPIRED, REFUNDED, REVOKED, and SUPERSEDED require `auto_renew_enabled = false`
- `ck_subscriptions_lifetime_status` Lifetime status is ACTIVE, REVOKED, or REFUNDED
- Partial unique `uq_subscriptions_owner_occupying` on (`owner_id`) where `status in ('ACTIVE','GRACE_PERIOD')`
- Partial unique `uq_subscriptions_provider_subscription` on (`provider`, `provider_subscription_id`) where `provider_subscription_id is not null`

The occupying index does not use `now()`. A stale ACTIVE row whose `expires_at` has passed still occupies the slot until a purchase transaction, under the account lock, marks it EXPIRED. Entitlement reads must still deny Premium from that stale row. Scheduler cleanup is optional.

The 72-hour mock grace duration is not a database constraint. Phase 8.4 applies `Duration.ofHours(72)` in lifecycle orchestration.

CHECK constraints use explicit `IS NULL` / `IS NOT NULL` so PostgreSQL three-valued logic cannot accept incomplete grace or pending rows.

## `subscription_transactions`

`SubscriptionTransactionEntity` extends `BaseEntity` and is `@Immutable`. History is append-only. No `updated_at`. No `@Version`.

| Column | PostgreSQL | Java | Null | Purpose |
|---|---|---|---|---|
| `id` | `uuid` | `UUID` | no | Primary key |
| `owner_id` | `uuid` | `UUID` | no | Account owner |
| `subscription_id` | `uuid` | `UUID` | yes | Related subscription when one exists |
| `provider` | `varchar(16)` | `SubscriptionProvider` | no | Event source |
| `provider_event_id` | `varchar(128)` | `String` | yes | Required for PROVIDER origin; null for INTERNAL |
| `provider_transaction_id` | `varchar(128)` | `String` | yes | Original payment identity; reusable across refund/revoke |
| `event_fingerprint` | `varchar(64)` | `String` | no | SHA-256 equality token, 64 lowercase hex characters |
| `event_origin` | `varchar(16)` | `SubscriptionEventOrigin` | no | PROVIDER or INTERNAL |
| `event_type` | `varchar(32)` | `SubscriptionEventType` | no | One history kind per recorded event |
| `status` | `varchar(16)` | `SubscriptionTransactionStatus` | no | APPLIED, FAILED, IGNORED |
| `amount` | `numeric(19,4)` | `BigDecimal` | yes | Exact money when present |
| `currency` | `varchar(3)` | `String` | yes | Three uppercase letters |
| `occurred_at` | `timestamptz` | `Instant` | no | Provider or internal event time |
| `recorded_at` | `timestamptz` | `Instant` | no | Application record time |
| `coverage_start_at` | `timestamptz` | `Instant` | yes | Inclusive paid-period start on applied payments |
| `coverage_end_at` | `timestamptz` | `Instant` | yes | Exclusive paid-period end; null for Lifetime |
| `purchased_plan` | `varchar(16)` | `SubscriptionPlan` | yes | Plan purchased by that payment |
| `original_transaction_id` | `uuid` | `UUID` | yes | Original payment for a refund |

`event_origin` distinguishes verified external provider events from future internally generated lifecycle rows. Internal rows must not fabricate a provider event id. This is not an event-sourcing architecture.

One verified external provider event produces at most one provider-backed history row. A renewal failure is stored as `RENEWAL_FAILED` / `APPLIED` while the subscription status becomes `GRACE_PERIOD`. There is no second `GRACE_STARTED` row for the same `provider_event_id`.

### Money

- No floating point.
- `NUMERIC(19,4)` and `VARCHAR(3)`.
- Amount and currency are both null or both present.
- Amount `>= 0`. Zero is distinct from absent money.
- Refund amounts are positive; event type determines direction.
- Java `SubscriptionMoney` rejects negative values, scale greater than 4, and more than 15 integer digits. Valid amounts are stored at scale 4 without rounding.
- PostgreSQL `NUMERIC(19,4)` rounds excess fractional digits before a CHECK can inspect them. JDBC insertion of `1.23456` stores `1.2346`. Database scale is therefore not a substitute for Java validation.
- Currency-specific minor-unit validation is a future provider responsibility.
- Commercial prices are not stored as schema defaults.

### Fingerprint contract

`event_fingerprint` is an event-equality mechanism. It is not authentication, signature verification, or payment proof.

Canonical SHA-256 input uses length-prefixed UTF-8 fields, a null marker byte, enum `name()`, `Instant` truncated to microseconds, opaque provider identifiers, and canonical `NUMERIC(19,4)` amounts. Field order is fixed:

1. provider
2. provider event id
3. provider subscription id
4. provider transaction id
5. event type
6. plan
7. occurred at
8. period start
9. period end
10. amount
11. currency

Excluded: trace id, HTTP request id, `recorded_at`, retry count, credentials, signatures, secrets, raw payloads.

Phase 8.2 implements the column, format check, Java format validation, and the canonical helper. Phase 8.4 binds that helper to `VerifiedPaymentEvent`. The canonical field list is unchanged. `originalProviderTransactionId` is stored and compared independently of the fingerprint. A reused event identifier with a different fingerprint or original payment reference is `EVENT_PAYLOAD_CONFLICT`.

### `subscription_transactions` constraints

- `pk_subscription_transactions`
- `fk_subscription_transactions_owner` references `accounts(id)` ON DELETE RESTRICT
- `fk_subscription_transactions_subscription_owner` foreign key (`owner_id`, `subscription_id`, `provider`) references `subscriptions(owner_id, id, provider)` ON DELETE RESTRICT
- Partial unique `uq_subscription_transactions_provider_event` on (`provider`, `provider_event_id`) where `provider_event_id is not null`
- Origin, event type, status, fingerprint, amount/currency, non-negative amount, and currency format checks
- `ck_subscription_transactions_subscription_required` allows a null `subscription_id` only for `PURCHASE_FAILED` or history status `FAILED` / `IGNORED`
- `ck_subscription_transactions_applied_payment_coverage` requires reconstructable coverage on every applied purchase, renewal, and lifetime activation

Independent foreign keys on `owner_id` and `subscription_id` would not prove that a history row belongs to the subscription owner. The composite key does. Including `provider` prevents a history row from claiming a different provider than its subscription. The unique constraint `uq_subscriptions_owner_id_provider` is the supporting parent key. V13 removed redundant `uq_subscriptions_owner_id`; primary-key lookup already identifies a subscription row.

A nullable `subscription_id` uses MATCH SIMPLE: when it is null, the composite foreign key is not checked. The owner foreign key still requires a real account.

Do not unique `provider_transaction_id` globally. A purchase, partial refund, and full refund may share it.

## Indexes

| Index | Columns / predicate | Purpose |
|---|---|---|
| `pk_subscriptions` | `id` | Row lookup |
| `uq_subscriptions_owner_id_provider` | (`owner_id`, `id`, `provider`) | Parent key for composite history FK |
| `uq_subscriptions_owner_occupying` | (`owner_id`) where ACTIVE or GRACE_PERIOD | One occupying grant |
| `uq_subscriptions_provider_subscription` | (`provider`, `provider_subscription_id`) where id present | Provider identity |
| `idx_subscriptions_owner_started` | (`owner_id`, `started_at desc`, `id desc`) | Owner subscription history with timestamp tie-break |
| `pk_subscription_transactions` | `id` | Row lookup |
| `uq_subscription_transactions_provider_event` | (`provider`, `provider_event_id`) where event id present | Deduplication |
| `idx_subscription_transactions_subscription_recorded` | (`subscription_id`, `recorded_at`, `id`) where subscription present | Subscription audit trail |
| `idx_subscription_transactions_owner_recorded` | (`owner_id`, `recorded_at desc`, `id desc`) | Account audit trail |
| `idx_subscription_transactions_provider_transaction` | (`provider`, `provider_transaction_id`) where present | Refund correlation |
| `idx_subscription_transactions_original` | (`original_transaction_id`) where present | Refunds against one original payment |
| `idx_subscription_purchase_requests_owner_status` | (`owner_id`, `status`) | In-flight purchase lookup |
| `uq_subscription_transactions_applied_charge` | (`provider`, `provider_transaction_id`) where APPLIED purchase, Lifetime, or renewal success | One applied financial charge per provider transaction |
| `uq_subscription_transactions_applied_refund` | (`provider`, `provider_transaction_id`) where APPLIED full or partial refund | One applied refund operation per provider refund transaction |
| `idx_subscription_transactions_paid_coverage` | (`subscription_id`, `coverage_start_at`, `coverage_end_at`) where APPLIED payment | Covering-period and remaining-coverage lookup |

No speculative performance indexes were added. The extra unique parent key is the cost of composite ownership integrity.

## Append-only guarantee

IMPLEMENTED protection:

- Hibernate `@Immutable`
- no public setters or mutation methods
- `SubscriptionTransactionRepository` extends `Repository`, not `JpaRepository`
- no delete or bulk-update methods
- `save()` inserts a new row; re-saving a loaded immutable entity does not issue an UPDATE

NOT claimed:

- Database-level immutability. Direct JDBC `UPDATE` or `DELETE` can still change history. Restricted roles and triggers were rejected for Phase 8.2 because test cleanup, future retention, and current database roles are not yet designed. Account deletion of a subscription that still has history is blocked by `ON DELETE RESTRICT`.

## Account deletion and retention

Operational tables still cascade from `accounts`. Subscription ownership and history use RESTRICT. An account without subscriptions keeps existing deletion behavior. An account with subscription rows cannot be silently deleted. Privacy erasure versus financial retention remains OPEN (OD-024, OD-032). Phase 8.2 does not implement account deletion workflow.

## Flyway order

| Version | File | Phase | Purpose |
|---|---|---|---|
| V10 | `V10__create_subscriptions.sql` | 8.2 | Create `subscriptions`, checks, occupying unique index |
| V11 | `V11__create_subscription_transactions.sql` | 8.2 | Create history table, composite ownership FK, event uniqueness |
| V12 | `V12__create_subscription_indexes.sql` | 8.2 | Secondary indexes listed above |
| V13 | `V13__strengthen_subscription_integrity.sql` | 8.3 | Drop redundant owner unique key; terminal auto-renew, Lifetime status, and identifier checks |
| V14 | `V14__subscription_lifecycle_integrity.sql` | 8.4 | Billing anchor, replacement link, refund original reference, purchase-request identity |
| V15 | `V15__strengthen_subscription_financial_integrity.sql` | 8.4.1 | Current billing period, purchase reservation recovery, applied charge and refund uniqueness |
| V16 | `V16__associate_payment_coverage_and_purchase_attempts.sql` | 8.4.2 | Payment coverage, confirmed pending plans, purchase attempt fencing, unpaid coverage gaps |
| V17 | `V17__derive_coverage_from_payment_periods.sql` | 8.4.3 | Require reconstructable payment coverage, drop obsolete gap columns, add paid-coverage lookup index |
| V18 | `V18__drop_accounts_premium.sql` | 8.5 | Drop `accounts.premium` after code migration. No Premium backfill. |

No `IF NOT EXISTS`. V16 backfills only coverage that can be joined from a completed purchase request, or from a subscription that has no later renewal. Renewal periods that cannot be reconstructed stay null. Attempt identifiers are generated for existing purchase requests. Hibernate `ddl-auto: validate` succeeds without an `AccountEntity.premium` mapping.
