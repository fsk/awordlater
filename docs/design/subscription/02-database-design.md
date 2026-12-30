# Database design

Status: PROPOSED. Not executable DDL. OD-010 remains OPEN until implementation review.

Highest applied migration at inspection: `V9__create_indexes.sql`. Next version: V10.

Two business tables are sufficient for approved lifecycle and idempotency if uniqueness and append-only history are enforced. No third table is required for the current rules.

## Naming

Use `owner_id` for the account foreign key. Current tables already use `owner_id`. `account_id` would split the convention without a query benefit.

## `subscriptions`

`SubscriptionEntity` extends `VersionedEntity`.

| Column | PostgreSQL | Java | Null | Default | Purpose | Control |
|---|---|---|---|---|---|---|
| `id` | `uuid` | `UUID` | no | `gen_random_uuid()` | Primary key | application |
| `owner_id` | `uuid` | `UUID` | no | none | Account owner | application |
| `plan` | `varchar(16)` | `SubscriptionPlan` | no | none | MONTHLY, YEARLY, LIFETIME | application after verified event |
| `status` | `varchar(16)` | `SubscriptionStatus` | no | none | Lifecycle | application |
| `provider` | `varchar(16)` | `SubscriptionProvider` | no | none | MOCK initially | application |
| `provider_subscription_id` | `varchar(128)` | `String` | yes | none | Provider subscription identity | provider |
| `started_at` | `timestamptz` | `Instant` | no | none | Inclusive validity start | application from verified event |
| `expires_at` | `timestamptz` | `Instant` | yes | none | Exclusive paid-period end; null for Lifetime | provider/application |
| `auto_renew_enabled` | `boolean` | `boolean` | no | none | Renewal preference | user/provider |
| `cancelled_at` | `timestamptz` | `Instant` | yes | none | When auto-renew was disabled | application |
| `grace_period_until` | `timestamptz` | `Instant` | yes | none | Exclusive grace end | application |
| `pending_plan` | `varchar(16)` | `SubscriptionPlan` | yes | none | Monthly↔Yearly target | application |
| `pending_plan_effective_at` | `timestamptz` | `Instant` | yes | none | When pending plan applies | application |
| `revoked_at` | `timestamptz` | `Instant` | yes | none | Revocation instant | application |
| `refunded_at` | `timestamptz` | `Instant` | yes | none | Full-refund instant | application |
| `created_at` | `timestamptz` | `Instant` | no | none | Audit | application |
| `updated_at` | `timestamptz` | `Instant` | no | none | Audit | application |
| `version` | `bigint` | `Long` | no | none | Optimistic lock | application |

Omitted candidate: none of the listed lifecycle fields are unnecessary except that `refunded_at` is added because REFUNDED and REVOKED are distinct terminal outcomes.

Example recurring row: MONTHLY, ACTIVE, MOCK, `auto_renew_enabled=true`, `expires_at=started_at + 1 month`, other optional timestamps null.

Example Lifetime row: LIFETIME, ACTIVE, `expires_at` null, `auto_renew_enabled=false`, grace and pending fields null.

### `subscriptions` constraints

- `pk_subscriptions` primary key (`id`)
- `fk_subscriptions_owner` foreign key (`owner_id`) references `accounts(id)` ON DELETE RESTRICT. Account deletion versus financial ownership is OD-024. Do not cascade.
- `ck_subscriptions_plan` `plan in ('MONTHLY','YEARLY','LIFETIME')`
- `ck_subscriptions_status` `status in ('PENDING','ACTIVE','GRACE_PERIOD','EXPIRED','REVOKED','REFUNDED')`
- `ck_subscriptions_provider` `provider in ('MOCK')` until a later provider is approved
- `ck_subscriptions_lifetime_no_expiry` Lifetime implies `expires_at is null` and `auto_renew_enabled = false` and grace/pending fields are null
- `ck_subscriptions_recurring_expiry` MONTHLY/YEARLY occupying or expired paid rows require `expires_at is not null` and `expires_at > started_at`
- `ck_subscriptions_grace` `grace_period_until` is null unless status is `GRACE_PERIOD` or a terminal status that left grace; when present, `grace_period_until = expires_at + interval '72 hours'` if the period-boundary proposal is accepted
- `ck_subscriptions_pending_plan` both pending columns null, or both present, `pending_plan in ('MONTHLY','YEARLY')`, current plan recurring, `pending_plan <> plan`, `pending_plan_effective_at = expires_at`
- `ck_subscriptions_cancelled` `cancelled_at` is null when `auto_renew_enabled = true`; Lifetime has `cancelled_at` null
- `ck_subscriptions_revoked` status `REVOKED` iff `revoked_at` is not null
- `ck_subscriptions_refunded` status `REFUNDED` iff `refunded_at` is not null
- Partial unique `uq_subscriptions_owner_occupying` on (`owner_id`) where `status in ('PENDING','ACTIVE','GRACE_PERIOD')`
- Partial unique `uq_subscriptions_provider_subscription` on (`provider`, `provider_subscription_id`) where `provider_subscription_id is not null`

Do not put `now()` in a partial index predicate.

The occupying unique index does not use current time. A stale ACTIVE row whose `expires_at` has passed still occupies the slot until the application, under the account lock, marks it EXPIRED or replaces it. Entitlement reads still deny Premium from that stale row.

## `subscription_transactions`

`SubscriptionTransactionEntity` extends `BaseEntity`. Append-only.

| Column | PostgreSQL | Java | Null | Default | Purpose | Control |
|---|---|---|---|---|---|---|
| `id` | `uuid` | `UUID` | no | `gen_random_uuid()` | Primary key | application |
| `owner_id` | `uuid` | `UUID` | no | none | Account history even if subscription insert failed | application |
| `subscription_id` | `uuid` | `UUID` | yes | none | Related subscription when one exists | application |
| `provider` | `varchar(16)` | `SubscriptionProvider` | no | none | Event source | provider |
| `provider_event_id` | `varchar(128)` | `String` | no | none | Idempotency key with provider | provider |
| `provider_transaction_id` | `varchar(128)` | `String` | yes | none | Original payment identity; reusable across refund/revoke | provider |
| `event_type` | `varchar(32)` | enum | no | none | Lifecycle or financial event kind | application classification |
| `status` | `varchar(16)` | enum | no | none | APPLIED, FAILED, IGNORED | application |
| `amount` | `numeric(12,2)` | `BigDecimal` | yes | none | Money when the event has an amount | provider |
| `currency` | `char(3)` | `String` | yes | none | ISO-4217 | provider |
| `occurred_at` | `timestamptz` | `Instant` | no | none | Provider or mock event time | provider |
| `recorded_at` | `timestamptz` | `Instant` | no | none | Application record time from `Clock` | application |

`owner_id` is not redundant. Failed purchases and rejected events still need an account-scoped audit row when no subscription exists. When `subscription_id` is present, application logic must keep `owner_id` equal to the subscription owner.

`transaction_type` and `event_type` are the same concern here. Use one `event_type`.

Proposed `event_type` values: `PURCHASE_SUCCEEDED`, `PURCHASE_FAILED`, `RENEWAL_SUCCEEDED`, `RENEWAL_FAILED`, `AUTO_RENEW_DISABLED`, `AUTO_RENEW_ENABLED`, `PLAN_CHANGE_SCHEDULED`, `PLAN_CHANGE_APPLIED`, `LIFETIME_ACTIVATED`, `GRACE_STARTED`, `GRACE_RECOVERED`, `GRACE_EXPIRED`, `EXPIRED`, `REFUND_FULL`, `REFUND_PARTIAL`, `REVOKED`.

Proposed transaction `status` values: `APPLIED`, `FAILED`, `IGNORED`.

Multiple status changes append new rows. Historical rows are never updated.

### Money

- No floating point.
- `NUMERIC(12,2)` is PROPOSED pending OD-033.
- `amount` and `currency` are both null or both present.
- `amount >= 0`. Partial refunds store the refunded amount on the refund event, not a mutated original purchase.
- Do not store approved commercial prices. Mock fixtures may use synthetic amounts.

### `subscription_transactions` constraints

- `pk_subscription_transactions`
- `fk_subscription_transactions_owner` references `accounts(id)` ON DELETE RESTRICT
- `fk_subscription_transactions_subscription` references `subscriptions(id)` ON DELETE RESTRICT
- `uq_subscription_transactions_provider_event` unique (`provider`, `provider_event_id`)
- `ck_subscription_transactions_amount_currency` both null or both present
- `ck_subscription_transactions_amount_non_negative` `amount is null or amount >= 0`
- `ck_subscription_transactions_currency` `currency is null or currency ~ '^[A-Z]{3}$'`

Do not unique `provider_transaction_id` globally. A purchase, refund, and revocation may share it (OD-027).

## Indexes

| Index | Justification |
|---|---|
| PK indexes | Row lookup |
| `uq_subscriptions_owner_occupying` | One occupying grant; also serves current-subscription lookup by owner |
| `uq_subscriptions_provider_subscription` | Provider identity |
| `idx_subscriptions_owner_started` (`owner_id`, `started_at desc`) | History of an account's subscriptions |
| `uq_subscription_transactions_provider_event` | Deduplication |
| `idx_subscription_transactions_subscription_recorded` (`subscription_id`, `recorded_at`) | Subscription audit trail |
| `idx_subscription_transactions_owner_recorded` (`owner_id`, `recorded_at desc`) | Account audit trail |
| `idx_subscription_transactions_provider_transaction` (`provider`, `provider_transaction_id`) where not null | Refund and revocation correlation |

Do not recreate indexes already covered by primary keys or unique constraints.

## Account deletion and retention

Current operational tables cascade from `accounts`. Subscription history should not. Use RESTRICT until OD-024 and OD-032 are reviewed. Privacy erasure versus financial retention is OPEN and must be decided before commercial release.

## Illustrative SQL

Documentation only. Do not apply.

```sql
-- V10__create_subscriptions.sql
create table subscriptions (
    id uuid not null default gen_random_uuid(),
    owner_id uuid not null,
    plan varchar(16) not null,
    status varchar(16) not null,
    provider varchar(16) not null,
    provider_subscription_id varchar(128),
    started_at timestamptz not null,
    expires_at timestamptz,
    auto_renew_enabled boolean not null,
    cancelled_at timestamptz,
    grace_period_until timestamptz,
    pending_plan varchar(16),
    pending_plan_effective_at timestamptz,
    revoked_at timestamptz,
    refunded_at timestamptz,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    version bigint not null,
    constraint pk_subscriptions primary key (id),
    constraint fk_subscriptions_owner
        foreign key (owner_id) references accounts (id) on delete restrict
    -- remaining checks and unique indexes as specified above
);

-- V11__create_subscription_transactions.sql
create table subscription_transactions (
    id uuid not null default gen_random_uuid(),
    owner_id uuid not null,
    subscription_id uuid,
    provider varchar(16) not null,
    provider_event_id varchar(128) not null,
    provider_transaction_id varchar(128),
    event_type varchar(32) not null,
    status varchar(16) not null,
    amount numeric(12,2),
    currency char(3),
    occurred_at timestamptz not null,
    recorded_at timestamptz not null,
    constraint pk_subscription_transactions primary key (id),
    constraint uq_subscription_transactions_provider_event
        unique (provider, provider_event_id)
);

-- V13__drop_accounts_premium.sql
-- Phase 8.5 only, after Java mappings are gone:
-- alter table accounts drop column premium;
```

## Flyway order

| Version | File | Phase | Purpose |
|---|---|---|---|
| V10 | `V10__create_subscriptions.sql` | 8.2 | Create `subscriptions`, checks, occupying unique index |
| V11 | `V11__create_subscription_transactions.sql` | 8.2 | Create history table, event uniqueness, FKs |
| V12 | `V12__create_subscription_indexes.sql` | 8.2 | Secondary indexes listed above |
| V13 | `V13__drop_accounts_premium.sql` | 8.5 | Drop `accounts.premium` after code migration |

If review prefers fewer files, V10 may include both tables and indexes. Do not put the column drop in 8.2.

Hibernate `ddl-auto: validate` must succeed after 8.2 with `AccountEntity.premium` still mapped, and after 8.5 with the field removed.

No backfill DML. No synthetic Lifetime rows. Test fixtures change in the implementation phase that needs Premium behavior.
