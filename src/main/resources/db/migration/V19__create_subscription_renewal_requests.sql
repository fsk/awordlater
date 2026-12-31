create table subscription_renewal_requests (
    id uuid not null default gen_random_uuid(),
    owner_id uuid not null,
    command_id varchar(128) not null,
    subscription_id uuid not null,
    provider varchar(16) not null,
    provider_subscription_id varchar(128) not null,
    plan varchar(16) not null,
    expected_period_start timestamptz not null,
    expected_period_end timestamptz not null,
    payment_attempt_id varchar(128) not null,
    request_fingerprint varchar(64) not null,
    status varchar(32) not null,
    provider_event_id varchar(128),
    provider_transaction_id varchar(128),
    occurred_at timestamptz,
    amount numeric(19, 4),
    currency varchar(3),
    reserved_at timestamptz not null,
    reserved_until timestamptz not null,
    claimed_at timestamptz,
    attempt_id uuid not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    version bigint not null,
    constraint pk_subscription_renewal_requests primary key (id),
    constraint uq_subscription_renewal_requests_owner_command
        unique (owner_id, command_id),
    constraint fk_subscription_renewal_requests_owner
        foreign key (owner_id) references accounts (id) on delete restrict,
    constraint fk_subscription_renewal_requests_subscription_owner
        foreign key (owner_id, subscription_id, provider)
        references subscriptions (owner_id, id, provider)
        on delete restrict,
    constraint ck_subscription_renewal_requests_plan
        check (plan in ('MONTHLY', 'YEARLY')),
    constraint ck_subscription_renewal_requests_provider
        check (provider in ('MOCK')),
    constraint ck_subscription_renewal_requests_status
        check (
            status in (
                'ACCEPTED',
                'CHARGED',
                'COMPLETED',
                'FAILED',
                'CANCELLED',
                'RECONCILIATION_REQUIRED'
            )
        ),
    constraint ck_subscription_renewal_requests_command_id
        check (
            char_length(command_id) between 1 and 128
            and command_id !~ '^[[:space:]]'
            and command_id !~ '[[:space:]]$'
        ),
    constraint ck_subscription_renewal_requests_provider_subscription_id
        check (
            char_length(btrim(provider_subscription_id)) > 0
            and char_length(provider_subscription_id) <= 128
        ),
    constraint ck_subscription_renewal_requests_payment_attempt_id
        check (
            char_length(payment_attempt_id) between 1 and 128
            and payment_attempt_id !~ '^[[:space:]]'
            and payment_attempt_id !~ '[[:space:]]$'
        ),
    constraint ck_subscription_renewal_requests_fingerprint
        check (request_fingerprint ~ '^[0-9a-f]{64}$'),
    constraint ck_subscription_renewal_requests_period
        check (expected_period_end > expected_period_start),
    constraint ck_subscription_renewal_requests_amount_currency
        check (
            (amount is null and currency is null)
            or (amount is not null and currency is not null)
        )
);

create index idx_subscription_renewal_requests_owner_status
    on subscription_renewal_requests (owner_id, status);

create unique index uq_subscription_renewal_requests_inflight_owner
    on subscription_renewal_requests (owner_id)
    where status in ('ACCEPTED', 'CHARGED', 'RECONCILIATION_REQUIRED');
