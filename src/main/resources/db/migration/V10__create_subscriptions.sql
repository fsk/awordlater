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
    constraint uq_subscriptions_owner_id unique (owner_id, id),
    constraint uq_subscriptions_owner_id_provider unique (owner_id, id, provider),
    constraint fk_subscriptions_owner
        foreign key (owner_id) references accounts (id) on delete restrict,
    constraint ck_subscriptions_plan
        check (plan in ('MONTHLY', 'YEARLY', 'LIFETIME')),
    constraint ck_subscriptions_status
        check (status in (
            'PENDING',
            'ACTIVE',
            'GRACE_PERIOD',
            'EXPIRED',
            'REVOKED',
            'REFUNDED',
            'SUPERSEDED'
        )),
    constraint ck_subscriptions_provider
        check (provider in ('MOCK')),
    constraint ck_subscriptions_provider_subscription_id
        check (
            provider_subscription_id is null
            or char_length(btrim(provider_subscription_id)) > 0
        ),
    constraint ck_subscriptions_lifetime
        check (
            plan <> 'LIFETIME'
            or (
                expires_at is null
                and auto_renew_enabled = false
                and grace_period_until is null
                and pending_plan is null
                and pending_plan_effective_at is null
                and cancelled_at is null
            )
        ),
    constraint ck_subscriptions_recurring_period
        check (
            plan = 'LIFETIME'
            or (
                expires_at is not null
                and expires_at > started_at
            )
        ),
    constraint ck_subscriptions_grace_status
        check (
            status <> 'GRACE_PERIOD'
            or (
                plan in ('MONTHLY', 'YEARLY')
                and expires_at is not null
                and grace_period_until is not null
                and grace_period_until > expires_at
            )
        ),
    constraint ck_subscriptions_grace_bounds
        check (
            grace_period_until is null
            or (
                plan in ('MONTHLY', 'YEARLY')
                and expires_at is not null
                and grace_period_until > expires_at
            )
        ),
    constraint ck_subscriptions_pending_plan
        check (
            (
                pending_plan is null
                and pending_plan_effective_at is null
            )
            or (
                pending_plan is not null
                and pending_plan_effective_at is not null
                and plan in ('MONTHLY', 'YEARLY')
                and pending_plan in ('MONTHLY', 'YEARLY')
                and pending_plan <> plan
                and expires_at is not null
                and pending_plan_effective_at = expires_at
                and status in ('ACTIVE', 'GRACE_PERIOD')
            )
        ),
    constraint ck_subscriptions_cancelled
        check (
            auto_renew_enabled = false
            or cancelled_at is null
        ),
    constraint ck_subscriptions_revoked
        check (
            (status = 'REVOKED' and revoked_at is not null)
            or (status <> 'REVOKED' and revoked_at is null)
        ),
    constraint ck_subscriptions_refunded
        check (
            (status = 'REFUNDED' and refunded_at is not null)
            or (status <> 'REFUNDED' and refunded_at is null)
        ),
    constraint ck_subscriptions_superseded
        check (
            status <> 'SUPERSEDED'
            or (
                plan in ('MONTHLY', 'YEARLY')
                and auto_renew_enabled = false
                and pending_plan is null
                and pending_plan_effective_at is null
            )
        )
);

create unique index uq_subscriptions_owner_occupying
    on subscriptions (owner_id)
    where status in ('ACTIVE', 'GRACE_PERIOD');

create unique index uq_subscriptions_provider_subscription
    on subscriptions (provider, provider_subscription_id)
    where provider_subscription_id is not null;
