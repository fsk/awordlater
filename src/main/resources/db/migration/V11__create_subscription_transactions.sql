create table subscription_transactions (
    id uuid not null default gen_random_uuid(),
    owner_id uuid not null,
    subscription_id uuid,
    provider varchar(16) not null,
    provider_event_id varchar(128),
    provider_transaction_id varchar(128),
    event_fingerprint varchar(64) not null,
    event_origin varchar(16) not null,
    event_type varchar(32) not null,
    status varchar(16) not null,
    amount numeric(19, 4),
    currency varchar(3),
    occurred_at timestamptz not null,
    recorded_at timestamptz not null,
    constraint pk_subscription_transactions primary key (id),
    constraint fk_subscription_transactions_owner
        foreign key (owner_id) references accounts (id) on delete restrict,
    constraint fk_subscription_transactions_subscription_owner
        foreign key (owner_id, subscription_id, provider)
        references subscriptions (owner_id, id, provider)
        on delete restrict,
    constraint ck_subscription_transactions_provider
        check (provider in ('MOCK')),
    constraint ck_subscription_transactions_origin
        check (event_origin in ('PROVIDER', 'INTERNAL')),
    constraint ck_subscription_transactions_event_type
        check (event_type in (
            'PURCHASE_SUCCEEDED',
            'PURCHASE_FAILED',
            'RENEWAL_SUCCEEDED',
            'RENEWAL_FAILED',
            'AUTO_RENEW_DISABLED',
            'AUTO_RENEW_ENABLED',
            'PLAN_CHANGE_SCHEDULED',
            'PLAN_CHANGE_APPLIED',
            'LIFETIME_ACTIVATED',
            'EXPIRED',
            'REFUND_FULL',
            'REFUND_PARTIAL',
            'REVOKED'
        )),
    constraint ck_subscription_transactions_status
        check (status in ('APPLIED', 'FAILED', 'IGNORED')),
    constraint ck_subscription_transactions_provider_event
        check (
            (
                event_origin = 'PROVIDER'
                and provider_event_id is not null
                and char_length(btrim(provider_event_id)) > 0
            )
            or (
                event_origin = 'INTERNAL'
                and provider_event_id is null
            )
        ),
    constraint ck_subscription_transactions_provider_transaction_id
        check (
            provider_transaction_id is null
            or char_length(btrim(provider_transaction_id)) > 0
        ),
    constraint ck_subscription_transactions_fingerprint
        check (event_fingerprint ~ '^[0-9a-f]{64}$'),
    constraint ck_subscription_transactions_subscription_required
        check (
            subscription_id is not null
            or event_type = 'PURCHASE_FAILED'
            or status in ('FAILED', 'IGNORED')
        ),
    constraint ck_subscription_transactions_amount_currency
        check (
            (amount is null and currency is null)
            or (amount is not null and currency is not null)
        ),
    constraint ck_subscription_transactions_amount_non_negative
        check (amount is null or amount >= 0),
    constraint ck_subscription_transactions_currency
        check (currency is null or currency ~ '^[A-Z]{3}$')
);

create unique index uq_subscription_transactions_provider_event
    on subscription_transactions (provider, provider_event_id)
    where provider_event_id is not null;
